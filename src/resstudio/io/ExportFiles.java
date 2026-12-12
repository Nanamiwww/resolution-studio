package resstudio.io;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import javax.imageio.ImageIO;

/** Keep the last good file if an encoder, write or close fails. */
public final class ExportFiles {
    private ExportFiles() {}

    public static File available(File directory, String suggestion, String extension) {
        String stem = suggestion.substring(0, suggestion.length() - extension.length());
        File choice = new File(directory, suggestion);
        for (int i = 2; choice.exists() && i < 10000; i++)
            choice = new File(directory, stem + " (" + i + ")" + extension);
        return choice;
    }

    interface Encoder { void write(OutputStream out) throws IOException; }

    static void write(File file, Encoder body) throws IOException {
        write(file, body, () -> {});
    }

    interface BeforeCommit { void check() throws IOException; }

    static void write(File file, Encoder body, BeforeCommit before) throws IOException {
        commit(file, body, before, true);
    }

    /** ATOMIC_MOVE may replace an existing target even without REPLACE_EXISTING. */
    static void writeNew(File file, Encoder body) throws IOException {
        commit(file, body, () -> {}, false);
    }

    private static void commit(File file, Encoder body, BeforeCommit before, boolean replace) throws IOException {
        Path target = file.toPath().toAbsolutePath();
        Path temporary = Files.createTempFile(target.getParent(), ".rs-export-", ".tmp");
        try {
            try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(temporary))) { body.write(out); }
            before.check();
            if (!replace) {
                Files.move(temporary, target);
                return;
            }
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static void png(File file, BufferedImage image) throws IOException {
        write(file, out -> {
            if (!ImageIO.write(image, "png", out)) throw new IOException("PNG 编码器不可用");
        });
    }
}
