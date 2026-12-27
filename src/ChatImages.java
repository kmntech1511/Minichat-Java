import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.CRC32;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.swing.Icon;

final class ChatImages {
    static final int AVATAR_LIMIT = 5 * 1024 * 1024;
    static final int AVATAR_ENCODED_LIMIT = 4 * ((AVATAR_LIMIT + 2) / 3);
    static final String AVATAR_SIZE_ERROR = "Ảnh đại diện tối đa 5 MB.";
    private static final String INVALID_AVATAR = "Ảnh bị hỏng hoặc không đúng định dạng JPG/PNG.";

    record Avatar(byte[] bytes, BufferedImage preview) {}

    private ChatImages() {}

    static Avatar loadAvatar(Path path) throws IOException {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        String expected = name.endsWith(".png") ? "png"
                : name.endsWith(".jpg") || name.endsWith(".jpeg") ? "jpeg" : "";
        if (expected.isEmpty()) throw new IOException("Chỉ chọn ảnh JPG hoặc PNG.");
        byte[] bytes;
        try (InputStream in = Files.newInputStream(path)) {
            bytes = in.readNBytes(AVATAR_LIMIT + 1);
        }
        return new Avatar(bytes, readAvatar(bytes, expected));
    }

    static BufferedImage readAvatar(byte[] bytes, String expected) throws IOException {
        if (bytes.length > AVATAR_LIMIT) throw new IOException(AVATAR_SIZE_ERROR);
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException(INVALID_AVATAR);
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!format.equals("png") && !format.equals("jpeg")) throw new IOException(INVALID_AVATAR);
                if (expected != null && !expected.equals(format)) throw new IOException(INVALID_AVATAR);
                if (format.equals("png")) checkPng(bytes);
                reader.setInput(stream);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if ((long) width * height > 64_000_000)
                    throw new IOException("Ảnh đại diện tối đa 64 triệu điểm ảnh.");
                boolean[] warning = {false};
                reader.addIIOReadWarningListener((source, message) -> warning[0] = true);
                ImageReadParam param = reader.getDefaultReadParam();
                int sample = Math.max(1, Math.min(width, height) / 512);
                param.setSourceSubsampling(sample, sample, 0, 0);
                BufferedImage decoded;
                try {
                    decoded = reader.read(0, param);
                } catch (IOException | RuntimeException e) {
                    throw new IOException(INVALID_AVATAR, e);
                }
                if (warning[0] || decoded == null) throw new IOException(INVALID_AVATAR);
                return avatarSource(decoded);
            } finally {
                reader.dispose();
            }
        } catch (IIOException | EOFException | RuntimeException e) {
            throw new IOException(INVALID_AVATAR, e);
        }
    }

    private static void checkPng(byte[] bytes) throws IOException {
        // ImageIO can decode the pixels of a PNG even when its final chunk is missing.
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            in.skipNBytes(8);
            while (in.available() >= 12) {
                int length = in.readInt();
                if (length < 0 || length > in.available() - 8) break;
                int start = bytes.length - in.available();
                int type = in.readInt();
                var crc = new CRC32();
                crc.update(bytes, start, length + 4);
                in.skipNBytes(length);
                if ((int) crc.getValue() != in.readInt()) break;
                if (type == 0x49454E44 && length == 0) return;
            }
        }
        throw new IOException(INVALID_AVATAR);
    }

    static BufferedImage readImage(byte[] bytes) {
        try (var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static BufferedImage avatarSource(BufferedImage source) {
        if (source == null) return null;
        int square = Math.min(source.getWidth(), source.getHeight());
        BufferedImage crop = source.getSubimage((source.getWidth() - square) / 2,
                (source.getHeight() - square) / 2, square, square);
        int size = Math.min(square, 512);
        var result = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(crop, 0, 0, size, size, null);
        g.dispose();
        return result;
    }

    static Icon avatar(BufferedImage source, String name, int size) {
        return new Icon() {
            private BufferedImage rendering;

            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }

            public void paintIcon(Component component, Graphics graphics, int x, int y) {
                Graphics2D g = (Graphics2D) graphics;
                int pixels = Math.max(1, (int) Math.ceil(size * Math.abs(g.getTransform().getScaleX())));
                if (rendering == null || rendering.getWidth() != pixels)
                    rendering = drawAvatar(source, name, pixels);
                g.drawImage(rendering, x, y, size, size, null);
            }
        };
    }

    private static BufferedImage drawAvatar(BufferedImage source, String name, int size) {
        var result = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int inset = Math.max(1, size / 32);
        int diameter = size - 2 * inset;
        var circle = new Ellipse2D.Double(inset, inset, diameter, diameter);
        g.setColor(new Color(40, 82, 149));
        g.fill(circle);
        if (source != null) {
            g.setComposite(AlphaComposite.SrcAtop);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(source, inset, inset, diameter, diameter, null);
            g.setComposite(AlphaComposite.SrcOver);
        } else {
            String initial = name.isBlank() ? "?" : new String(Character.toChars(name.codePointAt(0)));
            initial = initial.toUpperCase(Locale.ROOT);
            g.setColor(Color.WHITE);
            g.setFont(new Font("Segoe UI", Font.BOLD, Math.max(10, size / 3)));
            FontMetrics metrics = g.getFontMetrics();
            g.drawString(initial, (size - metrics.stringWidth(initial)) / 2,
                    (size + metrics.getAscent() - metrics.getDescent()) / 2);
        }
        g.setColor(new Color(185, 200, 220));
        g.draw(circle);
        g.dispose();
        return result;
    }
}
