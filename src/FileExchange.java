import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Locale;
import java.util.function.LongConsumer;

final class FileExchange {
    static final long LIMIT = 25L * 1024 * 1024;
    static final int TIMEOUT_MS = 120_000;

    private FileExchange() {}

    static String safeName(String original) {
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{C}<>:\"|?*]", "_").strip();
        name = name.replaceAll("[. ]+$", "");
        if (name.isBlank()) return "tep-dinh-kem";
        if (name.codePointCount(0, name.length()) > 100) {
            int extension = name.lastIndexOf('.');
            String suffix = extension > 0 && name.length() - extension < 16 ? name.substring(extension) : "";
            name = name.substring(0, name.offsetByCodePoints(0, 100 - suffix.length())) + suffix;
        }
        if (name.split("\\.", 2)[0].strip().matches("(?i)CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]"))
            name = "_" + name;
        return name;
    }

    static String readHeader(InputStream in) throws IOException {
        var bytes = new ByteArrayOutputStream();
        for (int ch; (ch = in.read()) != -1;) {
            if (ch == '\n') {
                String line = bytes.toString(StandardCharsets.UTF_8);
                return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            }
            if (bytes.size() >= 16_384) throw new IOException("Dòng điều khiển quá dài.");
            bytes.write(ch);
        }
        return null;
    }

    static void header(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    static void copy(InputStream in, OutputStream out, long size, LongConsumer progress) throws IOException {
        byte[] bytes = new byte[64 * 1024];
        for (long total = 0; total < size;) {
            int count = in.read(bytes, 0, (int) Math.min(bytes.length, size - total));
            if (count < 0) throw new EOFException("File chưa được truyền đầy đủ.");
            out.write(bytes, 0, count);
            total += count;
            progress.accept(total);
        }
    }

    static String sizeLabel(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }

    static boolean storedFile(Path path, long size) throws IOException {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == size;
    }
}
