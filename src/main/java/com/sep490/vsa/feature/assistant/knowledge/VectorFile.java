package com.sep490.vsa.feature.assistant.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

/**
 * The passages' vectors a read-only server made itself, kept in a file on its own disk
 * ({@code app.assistant.knowledge.vector-file}, blank = none). Such a server never writes kb_chunks, so without the file
 * every restart asked Gemini for all of them again: two minutes, and 169 texts of the free tier's day (nine restarts on
 * 22/12/2026 used the day up). Only vectors by content hash are kept, no text.
 * <p>
 * The file is a copy that can be made again: one of another model or length, cut short or not readable counts as none,
 * and a failure to write is only logged. A write goes to a file of its own that then takes the place of the old one, so
 * a reader never meets half a file.
 */
final class VectorFile {

    private static final Logger log = LoggerFactory.getLogger(VectorFile.class);

    /** "SKV1": the first four bytes, and the version of the layout. */
    private static final int MAGIC = 0x534B5631;
    /** More vectors than this are not believed (a file that is something else). */
    private static final int MAX_VECTORS = 100_000;

    private final Path path;

    private VectorFile(Path path) {
        this.path = path;
    }

    /** The file at this path (relative to the working folder); blank or not a path: none. */
    static VectorFile at(String path) {
        if (path == null || path.isBlank()) {
            return new VectorFile(null);
        }
        try {
            return new VectorFile(Path.of(path.strip()).toAbsolutePath().normalize());
        } catch (InvalidPathException e) {
            log.warn("Knowledge base: app.assistant.knowledge.vector-file is not a path, the vectors are kept in memory"
                    + " only: {}", e.getMessage());
            return new VectorFile(null);
        }
    }

    boolean enabled() {
        return path != null;
    }

    @Override
    public String toString() {
        return path == null ? "(none)" : path.toString();
    }

    /** The vectors of this model by content hash; empty when there is none to use. */
    Map<String, float[]> read(String model, int dimensions) {
        if (path == null || !Files.isRegularFile(path)) {
            return Map.of();
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (in.readInt() != MAGIC) {
                throw new IOException("not a file of vectors");
            }
            String of = in.readUTF();
            int dims = in.readInt();
            if (!of.equals(model) || dims != dimensions) {
                log.info("Knowledge base: the vectors in {} are of {}, not of {}: not used", path, of, model);
                return Map.of();
            }
            int count = in.readInt();
            if (count < 0 || count > MAX_VECTORS) {
                throw new IOException(count + " vectors");
            }
            Map<String, float[]> vectors = new HashMap<>();
            for (int i = 0; i < count; i++) {
                String hash = in.readUTF();
                float[] vector = new float[dims];
                for (int d = 0; d < dims; d++) {
                    vector[d] = in.readFloat();
                }
                if (KnowledgeSearchEngine.usable(vector, dims)) {
                    vectors.put(hash, vector);
                }
            }
            return vectors;
        } catch (IOException | RuntimeException e) {
            log.warn("Knowledge base: the vectors in {} could not be read, they are made again: {}", path, e.toString());
            return Map.of();
        }
    }

    /** Keeps exactly these vectors. */
    void write(String model, int dimensions, Map<String, float[]> vectors) {
        if (path == null) {
            return;
        }
        Path made = null;
        try {
            Files.createDirectories(path.getParent());
            made = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(made)))) {
                out.writeInt(MAGIC);
                out.writeUTF(model);
                out.writeInt(dimensions);
                out.writeInt(vectors.size());
                for (Map.Entry<String, float[]> entry : vectors.entrySet()) {
                    out.writeUTF(entry.getKey());
                    for (float value : entry.getValue()) {
                        out.writeFloat(value);
                    }
                }
            }
            try {
                Files.move(made, path, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(made, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Knowledge base: the vectors could not be kept in {} (made again after a restart): {}", path,
                    e.toString());
            deleteQuietly(made);
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        } catch (IOException ignored) {
            // a leftover .tmp file next to the vectors: harmless
        }
    }
}
