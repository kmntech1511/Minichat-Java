import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.concurrent.Semaphore;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class Passwords {
    static final String PREFIX = "$pbkdf2-sha256$";
    private static final int ROUNDS = 600_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Semaphore SLOTS = new Semaphore(4);

    private Passwords() {}

    static String hash(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        var encoder = Base64.getEncoder().withoutPadding();
        return PREFIX + ROUNDS + "$" + encoder.encodeToString(salt) + "$"
                + encoder.encodeToString(derive(password, salt, ROUNDS));
    }

    static boolean verify(String password, String stored) {
        if (!stored.startsWith(PREFIX) || password.length() > 4096) return false;
        try {
            String[] fields = stored.substring(PREFIX.length()).split("\\$", -1);
            if (fields.length != 3) return false;
            int rounds = Integer.parseInt(fields[0]);
            byte[] salt = Base64.getDecoder().decode(fields[1]);
            byte[] expected = Base64.getDecoder().decode(fields[2]);
            if (rounds < ROUNDS || rounds > 2_000_000 || salt.length != 16 || expected.length != 32) return false;
            return MessageDigest.isEqual(expected, derive(password, salt, rounds));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt, int rounds) {
        SLOTS.acquireUninterruptibly();
        char[] chars = password.toCharArray();
        var spec = new PBEKeySpec(chars, salt, rounds, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2 không khả dụng.", e);
        } finally {
            spec.clearPassword();
            Arrays.fill(chars, '\0');
            SLOTS.release();
        }
    }
}
