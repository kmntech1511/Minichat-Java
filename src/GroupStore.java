import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;

/** Group IDs stay fixed while names, pictures and membership change. */
final class GroupStore {
    record Group(String id, String name, String historyKey, String owner, Set<String> members,
                 Set<String> removed, boolean open, String avatar) {
        Group {
            members = Collections.unmodifiableSet(new LinkedHashSet<>(members));
            removed = Set.copyOf(removed);
        }
        String scope() { return "@" + id; }
        boolean member(String user) { return members.contains(user); }
        boolean mayJoin(String user) { return member(user) || (open && !removed.contains(user)); }
    }

    private final Path path;
    private volatile Map<String, Group> snapshot = Map.of();

    GroupStore(Path path) {
        this.path = path.toAbsolutePath();
    }

    void load(Predicate<String> accountExists) throws IOException {
        if (!Files.exists(path)) return;
        Map<String, Group> loaded = new LinkedHashMap<>();
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.isBlank()) continue;
                Group group;
                if (line.startsWith("G2|")) {
                    String[] p = line.split("\\|", -1);
                    if (p.length != 9) throw new IOException("Dữ liệu nhóm không hợp lệ.");
                    group = new Group(p[1], decode(p[2]), decode(p[3]), decode(p[4]), users(decode(p[5])),
                            users(decode(p[6])), "1".equals(p[7]), p[8]);
                } else {
                    String[] p = line.split(":", 2);
                    if (p.length != 2) throw new IOException("Không đọc được nhóm cũ.");
                    Set<String> members = users(p[1]);
                    String owner = members.stream().filter(accountExists).findFirst().orElse("");
                    String id = UUID.nameUUIDFromBytes(("minichat:" + p[0]).getBytes(StandardCharsets.UTF_8)).toString();
                    group = new Group(id, p[0], p[0], owner, members, Set.of(), true, "");
                }
                loaded.put(group.id, group);
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Dữ liệu nhóm không hợp lệ.", e);
        }
        snapshot = Collections.unmodifiableMap(loaded);
    }

    Collection<Group> all() { return snapshot.values(); }

    Group find(String key) {
        Group exact = snapshot.get(key);
        if (exact != null) return exact;
        return snapshot.values().stream().filter(g -> g.name.equalsIgnoreCase(key)).findFirst().orElse(null);
    }

    Group historical(String scope) {
        Map<String, Group> groups = snapshot;
        if (scope.startsWith("@") && groups.containsKey(scope.substring(1))) return groups.get(scope.substring(1));
        return groups.values().stream().filter(g -> !g.historyKey.isEmpty() && g.historyKey.equals(scope))
                .findFirst().orElse(null);
    }

    synchronized Group create(String name, String owner) throws IOException {
        ensureName(name, null);
        Group group = new Group(UUID.randomUUID().toString(), name, "", owner, Set.of(owner),
                Set.of(), false, "");
        commit(group.id, group);
        return group;
    }

    synchronized Group join(String key, String user) throws IOException {
        Group group = requireGroup(key);
        if (group.member(user) && !group.owner.isEmpty()) return group;
        if (!group.mayJoin(user)) throw new IllegalArgumentException("Hãy nhờ chủ nhóm thêm bạn vào nhóm.");
        Set<String> members = new LinkedHashSet<>(group.members);
        members.add(user);
        Group updated = new Group(group.id, group.name, group.historyKey,
                group.owner.isEmpty() ? user : group.owner, members, group.removed, group.open, group.avatar);
        commit(group.id, updated);
        return updated;
    }

    synchronized void change(String key, String actor, String operation, String value,
                             Predicate<String> accountExists) throws IOException {
        Group g = requireGroup(key);
        if (!g.member(actor)) throw new IllegalArgumentException("Bạn không còn trong nhóm.");
        boolean owner = g.owner.equals(actor);
        if (!owner && !"LEAVE".equals(operation)) throw new IllegalArgumentException("Chỉ chủ nhóm có quyền thực hiện.");
        if (owner && "LEAVE".equals(operation)) throw new IllegalArgumentException("Chủ nhóm có thể giải tán nhóm.");
        if ("DELETE".equals(operation)) {
            commit(g.id, null);
            return;
        }
        String name = g.name, avatar = g.avatar;
        Set<String> members = new LinkedHashSet<>(g.members);
        Set<String> removed = new HashSet<>(g.removed);
        switch (operation) {
            case "RENAME" -> {
                name = Validation.clean(value);
                ensureName(name, g.id);
            }
            case "AVATAR" -> avatar = value;
            case "ADD" -> {
                Set<String> selected = users(value);
                if (selected.isEmpty() || selected.stream().anyMatch(user -> !accountExists.test(user)))
                    throw new IllegalArgumentException("Có tài khoản không tồn tại.");
                members.addAll(selected);
                removed.removeAll(selected);
            }
            case "REMOVE" -> {
                if (g.owner.equals(value)) throw new IllegalArgumentException("Không thể xóa chủ nhóm.");
                if (!members.remove(value)) throw new IllegalArgumentException("Tài khoản không còn trong nhóm.");
                removed.add(value);
            }
            case "LEAVE" -> members.remove(actor);
            default -> throw new IllegalArgumentException("Thao tác nhóm không hợp lệ.");
        }
        commit(g.id, new Group(g.id, name, g.historyKey, g.owner, members, removed, g.open, avatar));
    }

    private Group requireGroup(String key) {
        Group group = find(key);
        if (group == null) throw new IllegalArgumentException("Nhóm không còn tồn tại.");
        return group;
    }

    private void ensureName(String name, String id) {
        String error = Validation.group(name);
        if (!error.isEmpty()) throw new IllegalArgumentException(error);
        Group existing = find(name);
        if (existing != null && !existing.id.equals(id)) throw new IllegalArgumentException("Tên nhóm đã được sử dụng.");
    }

    private void commit(String id, Group group) throws IOException {
        Map<String, Group> next = new LinkedHashMap<>(snapshot);
        if (group == null) next.remove(id);
        else next.put(id, group);
        Path temp = Files.createTempFile(path.getParent(), "minichat-groups-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                for (Group g : next.values()) {
                    writer.write("G2|" + g.id + "|" + encode(g.name) + "|" + encode(g.historyKey) + "|"
                            + encode(g.owner) + "|" + encode(String.join(",", g.members)) + "|"
                            + encode(String.join(",", g.removed)) + "|" + (g.open ? "1" : "0") + "|" + g.avatar);
                    writer.newLine();
                }
            }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        snapshot = Collections.unmodifiableMap(next);
    }

    private static Set<String> users(String names) {
        Set<String> values = new LinkedHashSet<>();
        for (String name : names.split(",")) if (!name.isEmpty()) values.add(name);
        return values;
    }

    private static String encode(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String text) {
        return new String(Base64.getDecoder().decode(text), StandardCharsets.UTF_8);
    }
}
