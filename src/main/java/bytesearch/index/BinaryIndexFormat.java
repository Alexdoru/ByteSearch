package bytesearch.index;

import bytesearch.ToolInfo;
import bytesearch.core.load.UsageException;
import bytesearch.core.model.Artifact;
import bytesearch.metadata.MetadataFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * The binary index format (SPEC §A6.3):
 * <pre>
 * magic "BSINDEX\0" | formatVersion int | toolVersion (u16 length + UTF-8)
 * | meta compressed length int | meta raw length int | meta (deflated: header, table of contents)
 * | one deflated section per artifact, in table-of-contents order
 * </pre>
 * Everything up to toolVersion must stay the same in every future format, so any version can tell which tool
 * version a file needs. Sections are compressed separately so an artifact can be loaded or skipped on its own.
 */
final class BinaryIndexFormat implements IndexFormat {

    static final BinaryIndexFormat INSTANCE = new BinaryIndexFormat();
    static final int FORMAT_VERSION = 2;

    private static final byte[] MAGIC = "BSINDEX\0".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_PREFIX = MAGIC.length + 4 + 2 + 0xFFFF + 8;

    private BinaryIndexFormat() {
    }

    @Override
    public int formatVersion() {
        return FORMAT_VERSION;
    }

    @Override
    public void write(IndexData data, Path file) {
        final List<Artifact> artifacts = new ArrayList<>();
        final List<IndexEntry.Role> roles = new ArrayList<>();
        for (final Artifact top : data.classpath()) {
            for (final Artifact artifact : top.withDescendants()) {
                artifacts.add(artifact);
                roles.add(IndexEntry.Role.CLASSPATH);
            }
        }
        for (final Artifact top : data.platform()) {
            for (final Artifact artifact : top.withDescendants()) {
                artifacts.add(artifact);
                roles.add(IndexEntry.Role.PLATFORM);
            }
        }
        final int[] rawLengths = new int[artifacts.size()];
        final List<byte[]> sections = IntStream.range(0, artifacts.size()).parallel()
                .mapToObj(i -> {
                    final byte[] raw = SectionCodec.encode(artifacts.get(i));
                    rawLengths[i] = raw.length;
                    return deflate(raw);
                })
                .toList();

        final Map<Artifact, Integer> positions = new IdentityHashMap<>();
        final ByteWriter meta = new ByteWriter();
        writeHeader(meta, data.header());
        meta.writeVarInt(artifacts.size());
        long offset = 0;
        for (int i = 0; i < artifacts.size(); i++) {
            final Artifact artifact = artifacts.get(i);
            positions.put(artifact, i);
            final Integer parent = artifact.getParent() == null ? null : positions.get(artifact.getParent());
            meta.writeByte(roles.get(i).ordinal());
            meta.writeSignedVarInt(parent == null ? -1 : parent);
            meta.writeChars(artifact.getFileName());
            meta.writeChars(artifact.getOrigin());
            meta.writeNullableChars(artifact.getSha256());
            meta.writeChars(artifact.getName());
            meta.writeNullableChars(artifact.getVersion());
            meta.writeNullableChars(artifact.getSourceUrlTemplate());
            meta.writeVarInt(artifact.getAttributes().size());
            for (final Map.Entry<String, String> attribute : artifact.getAttributes().entrySet()) {
                meta.writeChars(attribute.getKey());
                meta.writeNullableChars(attribute.getValue());
            }
            meta.writeVarInt(artifact.classes().size());
            meta.writeVarLong(offset);
            meta.writeVarInt(sections.get(i).length);
            meta.writeVarInt(rawLengths[i]);
            offset += sections.get(i).length;
        }
        final byte[] rawMeta = meta.toByteArray();
        final byte[] compressedMeta = deflate(rawMeta);

        final ByteWriter prefix = new ByteWriter();
        prefix.writeBytes(MAGIC);
        prefix.writeInt(data.header().formatVersion());
        final byte[] toolVersion = data.header().toolVersion().getBytes(StandardCharsets.UTF_8);
        prefix.writeByte(toolVersion.length >>> 8);
        prefix.writeByte(toolVersion.length);
        prefix.writeBytes(toolVersion);
        prefix.writeInt(compressedMeta.length);
        prefix.writeInt(rawMeta.length);
        prefix.writeBytes(compressedMeta);

        try {
            final Path absolute = file.toAbsolutePath();
            Files.createDirectories(absolute.getParent());
            final Path temp = Files.createTempFile(absolute.getParent(), absolute.getFileName().toString(), ".tmp");
            try {
                try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING)) {
                    writeFully(channel, prefix.toByteArray());
                    for (final byte[] section : sections) {
                        writeFully(channel, section);
                    }
                }
                Files.move(temp, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write index file " + file + ": " + e.getMessage(), e);
        }
    }

    @Override
    public IndexSummary summary(Path file) {
        return withChannel(file, channel -> {
            final Toc toc = readToc(file, channel);
            return new IndexSummary(toc.header(), toc.entries(), channel.size());
        });
    }

    @Override
    public IndexData read(Path file, Predicate<IndexEntry> include) {
        return withChannel(file, channel -> {
            final Toc toc = readToc(file, channel);
            final List<IndexEntry> entries = toc.entries();
            final Artifact[] artifacts = new Artifact[entries.size()];
            final List<Artifact> classpath = new ArrayList<>();
            final List<Artifact> platform = new ArrayList<>();
            final List<Integer> loaded = new ArrayList<>();
            for (int i = 0; i < entries.size(); i++) {
                final IndexEntry entry = entries.get(i);
                final Artifact parent;
                if (entry.topLevel()) {
                    if (!include.test(entry)) {
                        continue;
                    }
                    parent = null;
                } else {
                    if (entry.parent() >= i) {
                        throw new IndexCorruptException("nested artifact listed before its outer artifact");
                    }
                    parent = artifacts[entry.parent()];
                    if (parent == null) {
                        continue;
                    }
                }
                final Artifact artifact = new Artifact(null, entry.fileName(), entry.origin(), parent, entry.sha256());
                artifact.applyIdentity(entry.name(), entry.version(), entry.sourceUrlTemplate(), entry.attributes());
                artifacts[i] = artifact;
                loaded.add(i);
                if (entry.topLevel()) {
                    (entry.role() == IndexEntry.Role.PLATFORM ? platform : classpath).add(artifact);
                }
            }
            loaded.parallelStream().forEach(i -> {
                final byte[] compressed = readAt(channel, toc.sectionsStart() + toc.offsets()[i],
                        (int) entries.get(i).sectionSize());
                SectionCodec.decode(inflate(compressed, toc.rawLengths()[i]), artifacts[i]);
            });
            return new IndexData(toc.header(), classpath, platform);
        });
    }

    private record Toc(IndexHeader header, List<IndexEntry> entries, long[] offsets, int[] rawLengths,
                       long sectionsStart) {
    }

    private interface ChannelFunction<T> {
        T apply(FileChannel channel) throws IOException;
    }

    private static <T> T withChannel(Path file, ChannelFunction<T> function) {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            return function.apply(channel);
        } catch (IOException | UncheckedIOException e) {
            throw new UsageException("Cannot read index file " + file + ": " + e.getMessage());
        } catch (IndexCorruptException e) {
            throw new UsageException("Index file " + file + " is corrupt: " + e.getMessage());
        }
    }

    private static Toc readToc(Path file, FileChannel channel) throws IOException {
        final byte[] start = readAt(channel, 0, (int) Math.min(channel.size(), MAX_PREFIX));
        if (start.length < MAGIC.length + 6 || !Arrays.equals(start, 0, MAGIC.length, MAGIC, 0, MAGIC.length)) {
            throw new UsageException(file + " is not a ByteSearch index file");
        }
        final ByteReader prefix = new ByteReader(start);
        prefix.readBytes(MAGIC.length);
        final int formatVersion = prefix.readInt();
        final int toolVersionLength = prefix.readByte() << 8 | prefix.readByte();
        final String toolVersion = new String(prefix.readBytes(toolVersionLength), StandardCharsets.UTF_8);
        if (formatVersion != FORMAT_VERSION) {
            throw new IndexFormatException("Index file " + file + " has format version " + formatVersion
                    + " and needs bytesearch " + toolVersion + "; this bytesearch " + ToolInfo.version()
                    + " reads format version " + FORMAT_VERSION + ". Run bytesearch " + toolVersion
                    + " or rebuild the index file.");
        }
        final int compressedLength = prefix.readInt();
        final int rawLength = prefix.readInt();
        final long metaStart = MAGIC.length + 4 + 2 + toolVersionLength + 8;
        if (compressedLength < 0 || metaStart + compressedLength > channel.size()) {
            throw new IndexCorruptException("truncated header");
        }
        final ByteReader meta = new ByteReader(inflate(readAt(channel, metaStart, compressedLength), rawLength));
        final IndexHeader header = readHeader(meta, formatVersion, toolVersion);
        final int count = meta.readCount();
        final List<IndexEntry> entries = new ArrayList<>(count);
        final long[] offsets = new long[count];
        final int[] rawLengths = new int[count];
        final long sectionsStart = metaStart + compressedLength;
        for (int i = 0; i < count; i++) {
            final int role = meta.readByte();
            if (role >= IndexEntry.Role.values().length) {
                throw new IndexCorruptException("unknown artifact role " + role);
            }
            final int parent = meta.readSignedVarInt();
            final String fileName = meta.readChars();
            final String origin = meta.readChars();
            final String sha256 = meta.readNullableChars();
            final String name = meta.readChars();
            final String version = meta.readNullableChars();
            final String template = meta.readNullableChars();
            final int attributeCount = meta.readCount();
            final Map<String, String> attributes = new LinkedHashMap<>();
            for (int a = 0; a < attributeCount; a++) {
                attributes.put(meta.readChars(), meta.readNullableChars());
            }
            final int classCount = meta.readVarInt();
            offsets[i] = meta.readVarLong();
            final int sectionSize = meta.readVarInt();
            rawLengths[i] = meta.readVarInt();
            if (offsets[i] < 0 || sectionSize < 0 || sectionsStart + offsets[i] + sectionSize > channel.size()) {
                throw new IndexCorruptException("section of " + origin + " is out of bounds");
            }
            entries.add(new IndexEntry(IndexEntry.Role.values()[role], parent, fileName, origin, sha256, name, version,
                    template, attributes, classCount, sectionSize));
        }
        return new Toc(header, entries, offsets, rawLengths, sectionsStart);
    }

    private static void writeHeader(ByteWriter out, IndexHeader header) {
        out.writeChars(header.created());
        out.writeNullableChars(header.label());
        out.writeNullableChars(header.version());
        out.writeNullableChars(header.reflectionApis());
        out.writeVarInt(header.missing().size());
        for (final MetadataFile.Missing missing : header.missing()) {
            out.writeNullableChars(missing.name());
            out.writeNullableChars(missing.version());
            out.writeNullableChars(missing.reason());
        }
    }

    private static IndexHeader readHeader(ByteReader in, int formatVersion, String toolVersion) {
        final String created = in.readChars();
        final String label = in.readNullableChars();
        final String version = in.readNullableChars();
        final String reflectionApis = in.readNullableChars();
        final int missingCount = in.readCount();
        final List<MetadataFile.Missing> missing = new ArrayList<>(missingCount);
        for (int i = 0; i < missingCount; i++) {
            missing.add(new MetadataFile.Missing(in.readNullableChars(), in.readNullableChars(),
                    in.readNullableChars()));
        }
        return new IndexHeader(formatVersion, toolVersion, created, label, version, missing, reflectionApis);
    }

    private static byte[] deflate(byte[] raw) {
        final Deflater deflater = new Deflater();
        try {
            deflater.setInput(raw);
            deflater.finish();
            final ByteWriter out = new ByteWriter();
            final byte[] buffer = new byte[64 * 1024];
            while (!deflater.finished()) {
                final int n = deflater.deflate(buffer);
                out.writeBytes(n == buffer.length ? buffer : Arrays.copyOf(buffer, n));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    private static byte[] inflate(byte[] compressed, int rawLength) {
        if (rawLength < 0) {
            throw new IndexCorruptException("negative length");
        }
        final Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            final byte[] result = new byte[rawLength];
            int size = 0;
            while (!inflater.finished()) {
                final int n = inflater.inflate(result, size, rawLength - size);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary() || size == rawLength)) {
                    break;
                }
                size += n;
            }
            if (size != rawLength || !inflater.finished()) {
                throw new IndexCorruptException("compressed data has the wrong length");
            }
            return result;
        } catch (DataFormatException e) {
            throw new IndexCorruptException("bad compressed data: " + e.getMessage());
        } finally {
            inflater.end();
        }
    }

    private static byte[] readAt(FileChannel channel, long position, int length) {
        final ByteBuffer buffer = ByteBuffer.allocate(length);
        try {
            while (buffer.hasRemaining()) {
                if (channel.read(buffer, position + buffer.position()) < 0) {
                    throw new IndexCorruptException("unexpected end of file");
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return buffer.array();
    }

    private static void writeFully(FileChannel channel, byte[] bytes) throws IOException {
        final ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
    }
}
