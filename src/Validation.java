import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;

final class Validation {
    static final int MESSAGE_LIMIT = 2000;
    private static final List<DateTimeFormatter> BIRTH_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT));

    private Validation() {}

    static String clean(String value) {
        return value.strip();
    }

    private static boolean unsafe(String value) {
        return value.indexOf('|') >= 0 || value.codePoints().anyMatch(Character::isISOControl);
    }

    static String loginUser(String value) {
        if (value.isEmpty()) return "Nhập tên đăng nhập.";
        return unsafe(value) ? "Tên đăng nhập chứa ký tự không hợp lệ." : "";
    }

    static String username(String value) {
        if (value.isEmpty()) return "Nhập tên đăng nhập.";
        if (!value.matches("[a-zA-Z0-9._-]{3,32}"))
            return "Dùng 3–32 ký tự: chữ không dấu, số, dấu chấm, gạch ngang hoặc gạch dưới.";
        String base = value.split("\\.", 2)[0];
        if (base.matches("(?i)CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]") || value.endsWith("."))
            return "Tên đăng nhập này không dùng được.";
        return "";
    }

    static String loginPassword(String value) {
        if (value.isEmpty()) return "Nhập mật khẩu.";
        return unsafe(value) ? "Mật khẩu chứa ký tự không hợp lệ." : "";
    }

    static String password(String value) {
        String error = loginPassword(value);
        if (!error.isEmpty()) return error;
        if (value.length() < 6 || value.length() > 64) return "Mật khẩu cần từ 6 đến 64 ký tự.";
        return value.contains(":") ? "Mật khẩu không được chứa dấu hai chấm." : "";
    }

    static String confirmation(String password, String confirmation) {
        if (confirmation.isEmpty()) return "Nhập lại mật khẩu.";
        return password.equals(confirmation) ? "" : "Mật khẩu nhập lại không khớp.";
    }

    static String alias(String value) {
        if (value.isEmpty()) return "Nhập tên hiển thị.";
        if (value.codePointCount(0, value.length()) > 40) return "Tên hiển thị tối đa 40 ký tự.";
        return unsafe(value) || value.contains(":") ? "Tên hiển thị chứa ký tự không hợp lệ." : "";
    }

    static String gender(String value) {
        return value.length() > 30 || unsafe(value)
                ? "Giới tính tối đa 30 ký tự và không chứa ký tự phân cách." : "";
    }

    static String birth(String value) {
        if (value.isEmpty()) return "";
        for (DateTimeFormatter format : BIRTH_FORMATS) {
            try {
                LocalDate date = LocalDate.parse(value, format);
                if (date.getYear() < 1 || date.isAfter(LocalDate.now())) return "Ngày sinh không hợp lệ.";
                return "";
            } catch (DateTimeParseException ignored) {
                // Thử định dạng còn lại.
            }
        }
        return "Nhập ngày hợp lệ theo dd/MM/yyyy hoặc yyyy-MM-dd.";
    }

    static String phone(String value) {
        if (value.isEmpty() || value.matches("\\+?[0-9]{9,15}")) return "";
        return "Nhập 9–15 chữ số, có thể bắt đầu bằng +.";
    }

    static String message(String value) {
        if (value.isEmpty()) return "Tin nhắn không được để trống.";
        return value.codePointCount(0, value.length()) > MESSAGE_LIMIT
                ? "Tin nhắn tối đa " + MESSAGE_LIMIT + " ký tự." : "";
    }

    static String group(String value) {
        if (value.isEmpty()) return "Nhập tên nhóm.";
        if (value.length() > 60) return "Tên nhóm tối đa 60 ký tự.";
        return unsafe(value) || value.contains(":") || value.contains(",")
                ? "Tên nhóm chứa ký tự không hợp lệ." : "";
    }
}
