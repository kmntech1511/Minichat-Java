import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.LongConsumer;

final class FileClient implements AutoCloseable {
    private final String token;
    private final InetSocketAddress server;
    private final Set<Socket> active = new HashSet<>();
    private boolean closed;

    FileClient(InetSocketAddress server, String token) {
        this.server = server;
        this.token = token;
    }

    private static String encode(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private synchronized Socket reserve() throws IOException {
        if (closed || active.size() >= 3) throw new IOException("Bạn đang truyền quá nhiều file hoặc đã mất kết nối.");
        Socket socket = new Socket();
        active.add(socket);
        return socket;
    }

    private synchronized void release(Socket socket) {
        active.remove(socket);
    }

    @Override public synchronized void close() {
        closed = true;
        for (Socket socket : active) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        active.clear();
    }

    UUID upload(Path source, String kind, String destination, long size, LongConsumer progress) throws IOException {
        if (size < 0 || size > FileExchange.LIMIT) throw new IOException("Chỉ gửi được file tối đa 25 MB.");
        Socket socket = reserve();
        try (socket; var file = new BufferedInputStream(Files.newInputStream(source))) {
            connect(socket);
            var in = new BufferedInputStream(socket.getInputStream());
            var out = new BufferedOutputStream(socket.getOutputStream());
            FileExchange.header(out, "UPLOAD|" + token + "|" + kind + "|" + encode(destination) + "|"
                    + encode(source.getFileName().toString()) + "|" + size);
            String response = FileExchange.readHeader(in);
            if (!"READY".equals(response)) throw replyError(response);
            FileExchange.copy(file, out, size, progress);
            if (file.read() != -1) throw new IOException("File đã thay đổi khi đang gửi. Hãy gửi lại.");
            out.flush();
            socket.shutdownOutput();
            response = FileExchange.readHeader(in);
            if (response == null || !response.startsWith("OK|")) throw replyError(response);
            try {
                return UUID.fromString(response.substring(3));
            } catch (IllegalArgumentException e) {
                throw new IOException("Server trả về thông tin file không hợp lệ.", e);
            }
        } finally {
            release(socket);
        }
    }

    void download(UUID id, long size, Path target, boolean overwrite, LongConsumer progress) throws IOException {
        if (size < 0 || size > FileExchange.LIMIT) throw new IOException("Dung lượng file không hợp lệ.");
        Socket socket = reserve();
        Path staging = null;
        try (socket) {
            connect(socket);
            var in = new BufferedInputStream(socket.getInputStream());
            FileExchange.header(socket.getOutputStream(), "DOWNLOAD|" + token + "|" + id);
            String response = FileExchange.readHeader(in);
            if (!("OK|" + size).equals(response)) throw replyError(response);
            staging = Files.createTempFile(target.toAbsolutePath().getParent(), ".minichat-", ".part");
            try (var out = new BufferedOutputStream(Files.newOutputStream(staging))) {
                FileExchange.copy(in, out, size, progress);
                if (in.read() != -1) throw new IOException("Dung lượng nhận được không khớp.");
            }
            if (overwrite) Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            else Files.move(staging, target);
        } finally {
            release(socket);
            if (staging != null) Files.deleteIfExists(staging);
        }
    }

    private void connect(Socket socket) throws IOException {
        socket.connect(server, 5000);
        socket.setSoTimeout(FileExchange.TIMEOUT_MS);
    }

    private static IOException replyError(String line) {
        return new IOException(line != null && line.startsWith("ERR|") ? line.substring(4)
                : "Server không hoàn tất lượt truyền file. Hãy thử lại.");
    }
}
