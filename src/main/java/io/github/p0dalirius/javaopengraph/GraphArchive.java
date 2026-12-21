package io.github.p0dalirius.javaopengraph;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

final class GraphArchive {
    private static final Charset LEGACY_ZIP_CHARSET = Charset.forName("IBM437");

    private GraphArchive() {
    }

    static boolean write(Path file, Map<String, OpenGraph> payloads, boolean includeMetadata, Integer indent) {
        if (payloads == null || payloads.isEmpty()) {
            return false;
        }
        Map<String, String> serialized = new LinkedHashMap<>();
        try {
            for (var entry : payloads.entrySet()) {
                String name = entry.getKey();
                OpenGraph graph = entry.getValue();
                if (!isPayloadName(name) || graph == null || !graph.validateGraph().isValid()) {
                    return false;
                }
                serialized.put(name, graph.exportJson(includeMetadata, indent));
            }
            Path destination = file.toAbsolutePath();
            Path parent = destination.getParent();
            if (parent == null || Files.isDirectory(destination)) {
                return false;
            }
            Path staged = Files.createTempFile(parent, ".opengraph-", ".zip");
            try {
                try (var archive = new ZipOutputStream(Files.newOutputStream(staged))) {
                    for (var entry : serialized.entrySet()) {
                        archive.putNextEntry(new ZipEntry(entry.getKey()));
                        archive.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                        archive.closeEntry();
                    }
                }
                try {
                    Files.move(staged, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(staged, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(staged);
            }
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    static Map<String, OpenGraph> read(Path file) throws IOException {
        if (file.getFileSystem() != FileSystems.getDefault()) {
            // ZipFile needs a local file to verify and enumerate the central directory.
            Path staged = Files.createTempFile("opengraph-", ".zip");
            try {
                Files.copy(file, staged, StandardCopyOption.REPLACE_EXISTING);
                return read(staged);
            } finally {
                Files.deleteIfExists(staged);
            }
        }
        Map<String, OpenGraph> payloads = new LinkedHashMap<>();
        // ZipFile still uses UTF-8 for members carrying the ZIP UTF-8 flag.
        try (ZipFile archive = new ZipFile(file.toFile(), LEGACY_ZIP_CHARSET)) {
            var members = archive.entries();
            while (members.hasMoreElements()) {
                ZipEntry member = members.nextElement();
                String name = member.getName();
                if (!isPayloadName(name) || payloads.containsKey(name)) {
                    throw new IllegalArgumentException("Invalid or duplicate ZIP payload name: " + name);
                }
                payloads.put(name, readPayload(archive, member));
            }
        } catch (ZipException e) {
            throw new IllegalArgumentException("Could not read OpenGraph data ZIP: " + e.getMessage(), e);
        }
        if (payloads.isEmpty()) {
            throw new IllegalArgumentException("An OpenGraph data ZIP requires at least one JSON payload");
        }
        return payloads;
    }

    private static OpenGraph readPayload(ZipFile archive, ZipEntry member) throws IOException {
        OpenGraph graph = new OpenGraph();
        CRC32 checksum = new CRC32();
        try (var checked = new CheckedInputStream(archive.getInputStream(member), checksum)) {
            if (!(Json.parseArchiveMember(checked) instanceof Map<?, ?> data)
                    || !graph.importFromMap(data) || !graph.validateGraph().isValid()) {
                throw new IllegalArgumentException("Invalid OpenGraph ZIP payload: " + member.getName());
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Could not read ZIP payload: " + member.getName(), e);
        }
        if (checksum.getValue() != member.getCrc()) {
            throw new IllegalArgumentException("Invalid ZIP payload checksum: " + member.getName());
        }
        return graph;
    }

    private static boolean isPayloadName(String name) {
        return name != null && name.length() > ".json".length()
                && name.toLowerCase(Locale.ROOT).endsWith(".json")
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf('\0') < 0;
    }
}
