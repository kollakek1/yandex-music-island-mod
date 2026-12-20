import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Direct-mod packer tool for Yandex Music split APKs.
 *
 * What it does (JDK 11+, no third-party libraries):
 *   1. Parses AndroidManifest.xml (binary AXML), appends new strings to the string pool
 *      (existing string indices and the resource map stay untouched), rewrites the root
 *      "package" attribute and package-derived provider authorities, removes foreign
 *      <permission>/<permission-group>/<permission-tree> declarations (names outside the new
 *      package namespace; prevents INSTALL_FAILED_DUPLICATE_PERMISSION), and inserts exactly one
 *      <intent-filter><action android:name="..."/></intent-filter> into a target service.
 *   2. Rebuilds the APK zip: untouched entries are copied byte-for-byte (local header + extra +
 *      compressed payload); replaced/added entries are written with fresh headers. Stage files
 *      (e.g. classes*.dex, resources.arsc) can be merged into base.apk.
 *   3. Verifies package name, service action, provider authorities and zip integrity.
 *
 * Usage:
 *   build-base  <in.apk> <out.apk> <oldPkg> <newPkg> <serviceClass> <action> <stageDir|->
 *   build-split <in.apk> <out.apk> <oldPkg> <newPkg>
 *   verify      <apk> <expectedPkg> [<serviceClass> <action>]
 *   dump-authorities <apk>
 *   list        <apk> [nameFilter]
 */
public final class DirectModTool {

    static final String DEFAULT_OLD_PKG = "ru.yandex.music";
    static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    static final int ATTR_ID_NAME = 0x01010003;

    static final int CHUNK_STRING_POOL = 0x0001;
    static final int CHUNK_XML = 0x0003;
    static final int CHUNK_RESOURCE_MAP = 0x0180;
    static final int CHUNK_START_NAMESPACE = 0x0100;
    static final int CHUNK_END_NAMESPACE = 0x0101;
    static final int CHUNK_START_ELEMENT = 0x0102;
    static final int CHUNK_END_ELEMENT = 0x0103;
    static final int CHUNK_CDATA = 0x0104;

    static final int NO_INDEX = 0xFFFFFFFF;
    static final int TYPE_REFERENCE = 0x01;
    static final int TYPE_STRING = 0x03;
    static final int TYPE_INT_DEC = 0x10;
    static final int TYPE_INT_HEX = 0x11;
    static final int TYPE_INT_BOOLEAN = 0x12;
    static final int ATTR_ID_EXPORTED = 0x01010010;
    static final int ATTR_ID_FGS_TYPE = 0x01010599;

    // DOS timestamp for newly added zip entries: 1980-01-01 00:00:00 (deterministic).
    static final int FIXED_DOS_TIME = 0x0000;
    static final int FIXED_DOS_DATE = 0x0021;

    public static void main(String[] args) {
        try {
            if (args.length == 0) {
                usage();
                System.exit(2);
            }
            switch (args[0]) {
                case "build-base":
                    if (args.length != 8) { usage(); System.exit(2); }
                    buildBase(Path.of(args[1]), Path.of(args[2]), args[3], args[4], args[5], args[6], args[7]);
                    break;
                case "build-split":
                    if (args.length != 5) { usage(); System.exit(2); }
                    buildSplit(Path.of(args[1]), Path.of(args[2]), args[3], args[4]);
                    break;
                case "verify":
                    if (args.length == 3) {
                        verifyApk(Path.of(args[1]), args[2], null, null);
                    } else if (args.length == 5) {
                        verifyApk(Path.of(args[1]), args[2], args[3], args[4]);
                    } else {
                        usage();
                        System.exit(2);
                    }
                    break;
                case "dump-authorities":
                    if (args.length != 2) { usage(); System.exit(2); }
                    dumpAuthorities(Path.of(args[1]));
                    break;
                case "list":
                    if (args.length < 2 || args.length > 3) { usage(); System.exit(2); }
                    listApk(Path.of(args[1]), args.length == 3 ? args[2] : null);
                    break;
                default:
                    usage();
                    System.exit(2);
            }
        } catch (ToolException e) {
            System.err.println("ERROR: " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            System.err.println("ERROR: " + e);
            e.printStackTrace(System.err);
            System.exit(1);
        }
    }

    static void usage() {
        System.err.println("Usage:");
        System.err.println("  build-base  <in.apk> <out.apk> <oldPkg> <newPkg> <serviceClass> <action> <stageDir|->");
        System.err.println("  build-split <in.apk> <out.apk> <oldPkg> <newPkg>");
        System.err.println("  verify      <apk> <expectedPkg> [<serviceClass> <action>]");
        System.err.println("  dump-authorities <apk>");
        System.err.println("  list        <apk> [nameFilter]");
    }

    // ================================================================== commands

    static void buildBase(Path inApk, Path outApk, String oldPkg, String newPkg,
                          String serviceClass, String action, String stageArg) throws Exception {
        byte[] src = Files.readAllBytes(inApk);
        RawZip zip = RawZip.parse(src);
        RawZip.Entry me = zip.find("AndroidManifest.xml");
        if (me == null) throw new ToolException("AndroidManifest.xml not found in " + inApk);
        byte[] origManifest = zip.extract(me);
        if (crc32(origManifest) != me.crc) throw new ToolException("Original manifest CRC mismatch");

        Axml axml = Axml.parse(origManifest);
        axml.validate();
        System.out.println("[axml] original: " + origManifest.length + " bytes, " + axml.stringCount
                + " strings, " + axml.nodes.size() + " node chunks");
        axml.renamePackage(oldPkg, newPkg);
        axml.renameProviderAuthorities(oldPkg, newPkg);
        axml.removeForeignPermissionDeclarations(newPkg);
        axml.ensureServiceAction(serviceClass, action);
        byte[] patched = axml.serialize();
        System.out.println("[axml] patched:  " + patched.length + " bytes (+" + (patched.length - origManifest.length)
                + "), " + (axml.stringCount + axml.extraStrings.size()) + " strings");

        // Self-validation of the in-memory patched AXML.
        Axml check = Axml.parse(patched);
        check.validate();
        check.assertManifestPackage(newPkg);
        check.assertServiceAction(serviceClass, action);
        check.assertNoLegacyAuthorities(oldPkg, newPkg);
        check.assertNoForeignPermissionDeclarations(newPkg);

        Map<String, NewEntry> newEntries = new LinkedHashMap<>();
        newEntries.put("AndroidManifest.xml", NewEntry.manifest(patched, me));

        Path stageDir = null;
        if (!stageArg.equals("-")) {
            stageDir = Path.of(stageArg);
        }
        List<NewEntry> stageEntries = loadStage(stageDir);
        int replacedStage = 0;
        int addedStage = 0;
        for (NewEntry ne : stageEntries) {
            if (newEntries.containsKey(ne.name)) throw new ToolException("Duplicate stage entry " + ne.name);
            newEntries.put(ne.name, ne);
            if (zip.find(ne.name) != null) replacedStage++; else addedStage++;
        }

        byte[] result = rebuildZip(src, zip, newEntries);
        writeAtomic(outApk, result);

        // Self-check written file.
        RawZip outZip = RawZip.parse(Files.readAllBytes(outApk));
        if (outZip.entries.size() != zip.entries.size() + addedStage) {
            throw new ToolException("Unexpected entry count after rebuild: " + outZip.entries.size());
        }
        for (RawZip.Entry orig : zip.entries) {
            RawZip.Entry now = outZip.find(orig.name);
            if (now == null) throw new ToolException("Entry lost: " + orig.name);
            NewEntry ne = newEntries.get(orig.name);
            if (ne == null) {
                if (!Arrays.equals(orig.rawData, now.rawData) || !Arrays.equals(orig.localHeader, now.localHeader)
                        || orig.crc != now.crc || orig.method != now.method) {
                    throw new ToolException("Untouched entry changed: " + orig.name);
                }
            } else {
                byte[] expect = ne.data;
                if (!Arrays.equals(expect, outZip.extract(now))) {
                    throw new ToolException("Replaced entry content mismatch: " + orig.name);
                }
            }
        }
        for (Map.Entry<String, NewEntry> e : newEntries.entrySet()) {
            if (zip.find(e.getKey()) == null) {
                RawZip.Entry now = outZip.find(e.getKey());
                if (now == null || !Arrays.equals(e.getValue().data, outZip.extract(now))) {
                    throw new ToolException("Added entry mismatch: " + e.getKey());
                }
            }
        }
        byte[] outManifest = outZip.extract(outZip.find("AndroidManifest.xml"));
        Axml parsedOut = Axml.parse(outManifest);
        parsedOut.validate();
        parsedOut.assertManifestPackage(newPkg);
        parsedOut.assertServiceAction(serviceClass, action);
        parsedOut.assertNoLegacyAuthorities(oldPkg, newPkg);
        parsedOut.assertNoForeignPermissionDeclarations(newPkg);

        System.out.println("[zip] wrote " + outApk + " (" + result.length + " bytes); entries=" + outZip.entries.size()
                + " (original " + zip.entries.size() + ", stage replaced=" + replacedStage + ", stage added=" + addedStage + ")");
        System.out.println("[zip] all " + (zip.entries.size() - 1) + " non-stage original entries verified");
        System.out.println("[ok] package=" + newPkg + ", action=" + action + " on " + serviceClass);
    }

    static void buildSplit(Path inApk, Path outApk, String oldPkg, String newPkg) throws Exception {
        byte[] src = Files.readAllBytes(inApk);
        RawZip zip = RawZip.parse(src);
        RawZip.Entry me = zip.find("AndroidManifest.xml");
        if (me == null) throw new ToolException("AndroidManifest.xml not found in " + inApk);
        byte[] origManifest = zip.extract(me);
        if (crc32(origManifest) != me.crc) throw new ToolException("Original manifest CRC mismatch");

        Axml axml = Axml.parse(origManifest);
        axml.validate();
        axml.renamePackage(oldPkg, newPkg);
        axml.renameProviderAuthorities(oldPkg, newPkg);
        axml.removeForeignPermissionDeclarations(newPkg);
        byte[] patched = axml.serialize();

        Axml check = Axml.parse(patched);
        check.validate();
        check.assertManifestPackage(newPkg);
        check.assertNoLegacyAuthorities(oldPkg, newPkg);
        check.assertNoForeignPermissionDeclarations(newPkg);

        Map<String, NewEntry> newEntries = new LinkedHashMap<>();
        newEntries.put("AndroidManifest.xml", NewEntry.manifest(patched, me));
        byte[] result = rebuildZip(src, zip, newEntries);
        writeAtomic(outApk, result);

        RawZip outZip = RawZip.parse(Files.readAllBytes(outApk));
        if (outZip.entries.size() != zip.entries.size()) {
            throw new ToolException("Entry count changed after split rebuild");
        }
        for (RawZip.Entry orig : zip.entries) {
            RawZip.Entry now = outZip.find(orig.name);
            if (now == null) throw new ToolException("Entry lost: " + orig.name);
            if (orig.name.equals("AndroidManifest.xml")) {
                Axml outAxml = Axml.parse(outZip.extract(now));
                outAxml.validate();
                outAxml.assertManifestPackage(newPkg);
            } else if (!Arrays.equals(orig.rawData, now.rawData) || !Arrays.equals(orig.localHeader, now.localHeader)) {
                throw new ToolException("Untouched entry changed: " + orig.name);
            }
        }
        System.out.println("[split] " + inApk.getFileName() + " -> " + outApk.getFileName() + ": manifest "
                + origManifest.length + " -> " + patched.length + " bytes, entries=" + outZip.entries.size()
                + ", package=" + newPkg);
    }

    static void verifyApk(Path apk, String expectedPkg, String serviceClass, String action) throws Exception {
        RawZip zip = RawZip.parse(Files.readAllBytes(apk));
        RawZip.Entry me = zip.find("AndroidManifest.xml");
        if (me == null) throw new ToolException("AndroidManifest.xml not found in " + apk);
        byte[] manifest = zip.extract(me);
        if (crc32(manifest) != me.crc) throw new ToolException("AndroidManifest.xml CRC mismatch");
        Axml axml = Axml.parse(manifest);
        axml.validate();
        axml.assertManifestPackage(expectedPkg);
        boolean isDefaultOld = expectedPkg.equals(DEFAULT_OLD_PKG);
        if (!isDefaultOld) {
            axml.assertNoLegacyAuthorities(DEFAULT_OLD_PKG, expectedPkg);
            axml.assertNoForeignPermissionDeclarations(expectedPkg);
        }
        System.out.println("[verify] " + apk.getFileName() + ": package=" + expectedPkg + " (manifest "
                + manifest.length + " bytes, " + axml.stringCount + " strings, " + axml.nodes.size() + " node chunks)");
        if (serviceClass != null) {
            axml.assertServiceAction(serviceClass, action);
        }
        axml.printProviders();
        axml.printDeclaredPermissions();
        System.out.println("[ok] " + apk.getFileName());
    }

    static void dumpAuthorities(Path apk) throws Exception {
        RawZip zip = RawZip.parse(Files.readAllBytes(apk));
        RawZip.Entry me = zip.find("AndroidManifest.xml");
        if (me == null) throw new ToolException("AndroidManifest.xml not found in " + apk);
        Axml axml = Axml.parse(zip.extract(me));
        axml.validate();
        System.out.println("package=" + axml.manifestPackage());
        axml.printProviders();
        axml.printDeclaredPermissions();
    }

    static void listApk(Path apk, String filter) throws Exception {
        RawZip zip = RawZip.parse(Files.readAllBytes(apk));
        System.out.println(apk.getFileName() + ": entries=" + zip.entries.size() + " size=" + zip.bytes.length);
        for (RawZip.Entry e : zip.entries) {
            if (filter != null && !e.name.contains(filter)) continue;
            System.out.println(String.format("  %-60s method=%d flags=0x%04x comp=%d uncomp=%d crc=%08x time=%04x date=%04x extra=%d",
                    e.name, e.method, e.flags, e.compSize, e.uncompSize, e.crc, e.modTime, e.modDate, e.localExtra.length));
        }
    }

    // ================================================================== stage

    static List<NewEntry> loadStage(Path stageDir) throws Exception {
        List<NewEntry> out = new ArrayList<>();
        if (stageDir == null) {
            System.out.println("[stage] disabled (-)");
            return out;
        }
        if (!Files.exists(stageDir)) {
            System.out.println("[stage] " + stageDir + " does not exist; baseline build without stage entries");
            return out;
        }
        if (!Files.isDirectory(stageDir)) throw new ToolException("Stage path is not a directory: " + stageDir);
        List<Path> files;
        try (Stream<Path> s = Files.walk(stageDir)) {
            files = s.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString();
                        return !n.startsWith(".") && !n.endsWith(".tmp") && !n.endsWith(".log");
                    })
                    .sorted((a, b) -> relName(stageDir, a).compareTo(relName(stageDir, b)))
                    .collect(Collectors.toList());
        }
        if (files.isEmpty()) {
            System.out.println("[stage] " + stageDir + " is empty; baseline build without stage entries");
            return out;
        }
        System.out.println("[stage] " + stageDir + ": " + files.size() + " file(s)");
        for (Path f : files) {
            String name = relName(stageDir, f);
            if (name.equals("AndroidManifest.xml") || name.startsWith("META-INF/") || name.equals("META-INF")) {
                throw new ToolException("Stage must not provide " + name + " (manifest is patched, META-INF is reserved for signing)");
            }
            if (name.startsWith("/") || name.contains("..") || name.contains("\\")) {
                throw new ToolException("Invalid stage entry name: " + name);
            }
            byte[] data = Files.readAllBytes(f);
            NewEntry ne = new NewEntry(name, data);
            if (name.equals("resources.arsc")) {
                ne.forceMethod = 0; // resources.arsc must be stored and 4-byte aligned
            }
            out.add(ne);
            System.out.println(String.format("[stage]   %-40s %10d bytes  sha256=%s", name, data.length, sha256Hex(data)));
        }
        return out;
    }

    static String relName(Path base, Path file) {
        return base.relativize(file).toString().replace('\\', '/');
    }

    // ================================================================== zip writer

    static final class NewEntry {
        final String name;
        final byte[] data;
        Integer forceMethod; // null = auto
        int modTime = FIXED_DOS_TIME;
        int modDate = FIXED_DOS_DATE;
        boolean copyTimestampFromOriginal;

        NewEntry(String name, byte[] data) {
            this.name = name;
            this.data = data;
        }

        static NewEntry manifest(byte[] data, RawZip.Entry orig) {
            NewEntry ne = new NewEntry("AndroidManifest.xml", data);
            ne.modTime = orig.modTime;
            ne.modDate = orig.modDate;
            ne.copyTimestampFromOriginal = true;
            return ne;
        }
    }

    static byte[] rebuildZip(byte[] src, RawZip zip, Map<String, NewEntry> newEntries) throws Exception {
        List<RawZip.Entry> existing = zip.entries;
        List<String> addedNames = new ArrayList<>();
        for (String name : newEntries.keySet()) {
            if (zip.find(name) == null) addedNames.add(name);
            else if (!name.equals("AndroidManifest.xml") && zip.find(name) == null) {
                throw new ToolException("Internal error: replacement not found: " + name);
            }
        }
        addedNames.sort(String::compareTo);
        int totalEntries = existing.size() + addedNames.size();
        if (totalEntries > 0xFFFE) throw new ToolException("Too many entries for non-ZIP64 output");

        ByteArrayOutputStream out = new ByteArrayOutputStream(src.length + 1024 * 1024);
        List<byte[]> centralList = new ArrayList<>(totalEntries);
        long cursor = 0;

        for (RawZip.Entry e : existing) {
            NewEntry ne = newEntries.get(e.name);
            if (ne == null) {
                if (cursor > 0xFFFFFFFFL) throw new ToolException("ZIP offset exceeds 32 bits");
                byte[] central = Arrays.copyOf(e.centralRaw, e.centralRaw.length);
                putU32(central, 42, (int) cursor);
                out.write(e.localHeader);
                out.write(e.rawData);
                cursor += e.localHeader.length + (long) e.rawData.length;
                centralList.add(central);
            } else {
                WrittenEntry w = writeEntry(out, ne, e, cursor);
                cursor += w.writtenSize;
                centralList.add(makeCentral(w));
            }
        }
        for (String name : addedNames) {
            NewEntry ne = newEntries.get(name);
            WrittenEntry w = writeEntry(out, ne, null, cursor);
            cursor += w.writtenSize;
            centralList.add(makeCentral(w));
        }
        long cdOffset = cursor;
        for (byte[] c : centralList) {
            out.write(c);
            cursor += c.length;
        }
        long cdSize = cursor - cdOffset;
        if (cdOffset > 0xFFFFFFFFL || cdSize > 0xFFFFFFFFL) throw new ToolException("Output zip exceeds 32-bit limits");
        if (zip.comment.length > 0xFFFF) throw new ToolException("ZIP comment too long");

        ByteArrayOutputStream eocd = new ByteArrayOutputStream();
        writeU32(eocd, 0x06054b50);
        writeU16(eocd, 0);
        writeU16(eocd, 0);
        writeU16(eocd, totalEntries);
        writeU16(eocd, totalEntries);
        writeU32(eocd, (int) cdSize);
        writeU32(eocd, (int) cdOffset);
        writeU16(eocd, zip.comment.length);
        eocd.write(zip.comment);
        out.write(eocd.toByteArray());
        return out.toByteArray();
    }

    static final class WrittenEntry {
        long localOffset;
        long writtenSize;
        int method, flags, modTime, modDate, crc, compSize, uncompSize;
        byte[] nameBytes;
    }

    static WrittenEntry writeEntry(ByteArrayOutputStream out, NewEntry ne, RawZip.Entry orig, long offset) throws Exception {
        int method;
        if (ne.forceMethod != null) {
            method = ne.forceMethod;
        } else if (ne.name.equals("resources.arsc")) {
            method = 0;
        } else if (orig != null && (orig.method == 0 || orig.method == 8)) {
            method = orig.method;
        } else if (ne.name.matches("classes([2-9]|[1-9][0-9]+)?\\.dex")) {
            method = 0; // keep dex files uncompressed like the original base.apk
        } else {
            method = 8;
        }
        byte[] comp;
        if (method == 0) {
            comp = ne.data;
        } else if (method == 8) {
            comp = deflate(ne.data);
        } else {
            throw new ToolException("Unsupported method " + method + " for " + ne.name);
        }
        int crc = (int) crc32(ne.data);
        byte[] nameBytes = ne.name.getBytes(StandardCharsets.UTF_8);
        int flags = 0;
        for (int i = 0; i < ne.name.length(); i++) {
            if (ne.name.charAt(i) > 0x7F) { flags = 0x0800; break; }
        }
        int verNeeded = 20;
        int modTime = ne.modTime;
        int modDate = ne.modDate;

        ByteBuffer lh = ByteBuffer.allocate(30 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        lh.putInt(0x04034b50);
        lh.putShort((short) verNeeded);
        lh.putShort((short) flags);
        lh.putShort((short) method);
        lh.putShort((short) modTime);
        lh.putShort((short) modDate);
        lh.putInt(crc);
        lh.putInt(comp.length);
        lh.putInt(ne.data.length);
        lh.putShort((short) nameBytes.length);
        lh.putShort((short) 0);
        lh.put(nameBytes);
        out.write(lh.array());
        out.write(comp);

        WrittenEntry w = new WrittenEntry();
        w.localOffset = offset;
        w.writtenSize = lh.capacity() + (long) comp.length;
        w.method = method;
        w.flags = flags;
        w.modTime = modTime;
        w.modDate = modDate;
        w.crc = crc;
        w.compSize = comp.length;
        w.uncompSize = ne.data.length;
        w.nameBytes = nameBytes;
        return w;
    }

    static byte[] makeCentral(WrittenEntry w) {
        ByteBuffer c = ByteBuffer.allocate(46 + w.nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        c.putInt(0x02014b50);
        c.putShort((short) 20); // version made by
        c.putShort((short) 20); // version needed
        c.putShort((short) w.flags);
        c.putShort((short) w.method);
        c.putShort((short) w.modTime);
        c.putShort((short) w.modDate);
        c.putInt(w.crc);
        c.putInt(w.compSize);
        c.putInt(w.uncompSize);
        c.putShort((short) w.nameBytes.length);
        c.putShort((short) 0); // extra
        c.putShort((short) 0); // comment
        c.putShort((short) 0); // disk start
        c.putShort((short) 0); // internal attrs
        c.putInt(0);           // external attrs
        c.putInt((int) w.localOffset);
        c.put(w.nameBytes);
        return c.array();
    }

    static void writeAtomic(Path out, byte[] bytes) throws Exception {
        Path abs = out.toAbsolutePath();
        if (abs.getParent() != null) Files.createDirectories(abs.getParent());
        Path tmp = abs.resolveSibling(abs.getFileName().toString() + ".tmp");
        Files.write(tmp, bytes);
        try {
            Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ================================================================== helpers

    static int align4(int v) {
        return (v + 3) & ~3;
    }

    static ByteBuffer u(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    static long crc32(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b);
        return c.getValue();
    }

    static String sha256Hex(byte[] b) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x & 0xFF));
        return sb.toString();
    }

    static byte[] deflate(byte[] data) {
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION, true);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, data.length / 3));
        byte[] buf = new byte[16384];
        while (!d.finished()) {
            int n = d.deflate(buf);
            out.write(buf, 0, n);
        }
        d.end();
        return out.toByteArray();
    }

    static byte[] inflate(byte[] raw, long uncompSize, String what) throws ToolException {
        if (uncompSize > Integer.MAX_VALUE - 8) throw new ToolException("Entry too large: " + what);
        try {
            Inflater inf = new Inflater(true);
            inf.setInput(raw);
            byte[] out = new byte[(int) uncompSize];
            int n = 0;
            while (n < out.length) {
                int r = inf.inflate(out, n, out.length - n);
                if (r == 0) {
                    if (inf.finished() || inf.needsInput() || inf.needsDictionary()) break;
                }
                n += r;
            }
            byte[] extra = new byte[1];
            int rest = inf.finished() ? 0 : inf.inflate(extra);
            inf.end();
            if (n != out.length || rest != 0) {
                throw new ToolException("Inflate size mismatch for " + what + ": got " + n + " expected " + out.length);
            }
            return out;
        } catch (DataFormatException ex) {
            throw new ToolException("Inflate failed for " + what + ": " + ex.getMessage());
        }
    }

    static void putU16(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >>> 8) & 0xFF);
    }

    static void putU32(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >>> 8) & 0xFF);
        b[off + 2] = (byte) ((v >>> 16) & 0xFF);
        b[off + 3] = (byte) ((v >>> 24) & 0xFF);
    }

    static void writeU16(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
    }

    static void writeU32(ByteArrayOutputStream o, int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
        o.write((v >>> 16) & 0xFF);
        o.write((v >>> 24) & 0xFF);
    }

    static final class ToolException extends Exception {
        ToolException(String m) { super(m); }
    }

    // ================================================================== AXML

    static final class Node {
        int type;
        int offset;
        int line;
        int comment;
        int ns;
        int nameIdx;
        String name;
        int attrStart;
        int attrSize;
        int attrCount;
        int idIndex;
        int classIndex;
        int styleIndex;
        int[] attrNs;
        int[] attrName;
        int[] attrRaw;
        int[] attrType;
        int[] attrData;
        byte[] raw; // current bytes; start-element attr mutations patch this copy

        boolean isStart() { return type == CHUNK_START_ELEMENT; }
        boolean isEnd() { return type == CHUNK_END_ELEMENT; }
    }

    static final class Axml {
        byte[] data;
        int headerSize;
        int spOffset;
        int spSize;
        int spHeaderSize;
        int stringCount;
        int styleCount;
        int flags;
        int stringsStart;
        int stylesStart;
        boolean utf8;
        String[] strings;
        int[] stringOffsets;
        int[] styleOffsets;
        int tableGap;
        byte[] oldStringData;
        byte[] styleData = new byte[0];
        byte[] resourceMapRaw = new byte[0];
        int[] resourceIds = new int[0];
        final List<String> extraStrings = new ArrayList<>();
        final List<Node> nodes = new ArrayList<>();

        static Axml parse(byte[] data) throws ToolException {
            Axml a = new Axml();
            a.data = data;
            if (data.length < 8) throw new ToolException("AXML too short");
            ByteBuffer bb = u(data);
            int type = bb.getShort(0) & 0xFFFF;
            if (type != CHUNK_XML) throw new ToolException("Not an AXML file (type=0x" + Integer.toHexString(type) + ")");
            a.headerSize = bb.getShort(2) & 0xFFFF;
            if (a.headerSize != 8) throw new ToolException("Unexpected XML headerSize=" + a.headerSize);
            int total = bb.getInt(4);
            if (total != data.length) throw new ToolException("AXML size field " + total + " != file length " + data.length);
            a.spOffset = a.headerSize;
            a.parseStringPool(bb);
            int pos = a.spOffset + a.spSize;
            if (pos + 8 <= data.length && (bb.getShort(pos) & 0xFFFF) == CHUNK_RESOURCE_MAP) {
                int hs = bb.getShort(pos + 2) & 0xFFFF;
                int size = bb.getInt(pos + 4);
                if (hs != 8 || size < 8 || pos + size > data.length || ((size - hs) % 4) != 0) {
                    throw new ToolException("Invalid resource map chunk at " + pos);
                }
                a.resourceMapRaw = Arrays.copyOfRange(data, pos, pos + size);
                int n = (size - hs) / 4;
                a.resourceIds = new int[n];
                for (int i = 0; i < n; i++) a.resourceIds[i] = bb.getInt(pos + hs + i * 4);
                pos += size;
            }
            while (pos < data.length) {
                if (pos + 8 > data.length) throw new ToolException("Truncated chunk header at " + pos);
                Node n = new Node();
                n.offset = pos;
                n.type = bb.getShort(pos) & 0xFFFF;
                int hs = bb.getShort(pos + 2) & 0xFFFF;
                int size = bb.getInt(pos + 4);
                if (size < 8 || hs < 8 || hs > size || pos + size > data.length) {
                    throw new ToolException("Invalid chunk at " + pos + " (type=0x" + Integer.toHexString(n.type)
                            + ", headerSize=" + hs + ", size=" + size + ")");
                }
                if (n.type == CHUNK_START_ELEMENT || n.type == CHUNK_END_ELEMENT) {
                    if (hs != 16) throw new ToolException("Unexpected node headerSize=" + hs + " at " + pos);
                    n.line = bb.getInt(pos + 8);
                    n.comment = bb.getInt(pos + 12);
                    n.ns = bb.getInt(pos + 16);
                    n.nameIdx = bb.getInt(pos + 20);
                    n.name = a.string(n.nameIdx);
                    if (n.ns != NO_INDEX) a.string(n.ns);
                    if (n.type == CHUNK_START_ELEMENT) {
                        n.attrStart = bb.getShort(pos + 24) & 0xFFFF;
                        n.attrSize = bb.getShort(pos + 26) & 0xFFFF;
                        int count = bb.getShort(pos + 28) & 0xFFFF;
                        n.idIndex = bb.getShort(pos + 30) & 0xFFFF;
                        n.classIndex = bb.getShort(pos + 32) & 0xFFFF;
                        n.styleIndex = bb.getShort(pos + 34) & 0xFFFF;
                        if (n.attrSize != 20 || n.attrStart < 20) {
                            throw new ToolException("Unsupported attribute layout: attrStart=" + n.attrStart
                                    + " attrSize=" + n.attrSize + " at " + pos);
                        }
                        long attrsBase = (long) pos + 16 + n.attrStart;
                        if (attrsBase + (long) count * n.attrSize > (long) pos + size) {
                            throw new ToolException("Attributes exceed chunk bounds at " + pos);
                        }
                        n.attrCount = count;
                        n.attrNs = new int[count];
                        n.attrName = new int[count];
                        n.attrRaw = new int[count];
                        n.attrType = new int[count];
                        n.attrData = new int[count];
                        for (int i = 0; i < count; i++) {
                            int p = (int) attrsBase + i * n.attrSize;
                            n.attrNs[i] = bb.getInt(p);
                            n.attrName[i] = bb.getInt(p + 4);
                            n.attrRaw[i] = bb.getInt(p + 8);
                            int vSize = bb.getShort(p + 12) & 0xFFFF;
                            int res0 = bb.get(p + 14) & 0xFF;
                            int vType = bb.get(p + 15) & 0xFF;
                            int vData = bb.getInt(p + 16);
                            if (vSize != 8 || res0 != 0) throw new ToolException("Unexpected Res_value header at " + p);
                            n.attrType[i] = vType;
                            n.attrData[i] = vData;
                            if (n.attrNs[i] != NO_INDEX) a.string(n.attrNs[i]);
                            a.string(n.attrName[i]);
                            if (vType == TYPE_STRING) {
                                a.string(vData);
                                if (n.attrRaw[i] != NO_INDEX && n.attrRaw[i] != vData) {
                                    throw new ToolException("Mismatched raw/typed string attr at " + p);
                                }
                            } else if (n.attrRaw[i] != NO_INDEX) {
                                a.string(n.attrRaw[i]);
                            }
                        }
                    }
                } else if (n.type == CHUNK_START_NAMESPACE || n.type == CHUNK_END_NAMESPACE) {
                    if (hs != 16 || size != 24) throw new ToolException("Unexpected namespace chunk at " + pos);
                    a.string(bb.getInt(pos + 16));
                    a.string(bb.getInt(pos + 20));
                } else if (n.type == CHUNK_CDATA) {
                    if (hs != 16 || size != 28) throw new ToolException("Unexpected CDATA chunk at " + pos);
                } else {
                    throw new ToolException("Unexpected chunk type 0x" + Integer.toHexString(n.type) + " at " + pos);
                }
                n.raw = Arrays.copyOfRange(data, pos, pos + size);
                a.nodes.add(n);
                pos += size;
            }
            if (pos != data.length) throw new ToolException("Chunk walk ended at " + pos + ", file length " + data.length);
            return a;
        }

        void parseStringPool(ByteBuffer bb) throws ToolException {
            int p = spOffset;
            int type = bb.getShort(p) & 0xFFFF;
            int hs = bb.getShort(p + 2) & 0xFFFF;
            int size = bb.getInt(p + 4);
            if (type != CHUNK_STRING_POOL) throw new ToolException("First chunk is not a string pool (type=0x" + Integer.toHexString(type) + ")");
            if (hs != 28 || size < hs || p + size > data.length) {
                throw new ToolException("Invalid string pool header (headerSize=" + hs + ", size=" + size + ")");
            }
            this.spSize = size;
            this.spHeaderSize = hs;
            this.stringCount = bb.getInt(p + 8);
            this.styleCount = bb.getInt(p + 12);
            this.flags = bb.getInt(p + 16);
            this.stringsStart = bb.getInt(p + 20);
            this.stylesStart = bb.getInt(p + 24);
            this.utf8 = (flags & 0x100) != 0;
            long tableEnd = (long) hs + 4L * (stringCount + styleCount);
            if (stringsStart < tableEnd || stringsStart > size) {
                throw new ToolException("Invalid stringsStart=" + stringsStart + " (tableEnd=" + tableEnd + ", size=" + size + ")");
            }
            this.tableGap = (int) (stringsStart - tableEnd);
            int stringDataEnd = size;
            if (styleCount > 0) {
                if (stylesStart < stringsStart || stylesStart > size) throw new ToolException("Invalid stylesStart=" + stylesStart);
                stringDataEnd = stylesStart;
            }
            if (stringDataEnd < stringsStart) throw new ToolException("String data region is negative");
            this.stringOffsets = new int[stringCount];
            for (int i = 0; i < stringCount; i++) stringOffsets[i] = bb.getInt(p + hs + i * 4);
            this.styleOffsets = new int[styleCount];
            for (int i = 0; i < styleCount; i++) styleOffsets[i] = bb.getInt(p + hs + 4 * stringCount + i * 4);
            this.oldStringData = Arrays.copyOfRange(data, p + stringsStart, p + stringDataEnd);
            this.strings = new String[stringCount];
            for (int i = 0; i < stringCount; i++) {
                int off = stringOffsets[i];
                if (off < 0 || off >= oldStringData.length) {
                    throw new ToolException("String offset out of bounds: #" + i + " off=" + off);
                }
                this.strings[i] = decodeString(oldStringData, off, oldStringData.length, utf8);
                if (this.strings[i] == null) throw new ToolException("Cannot decode string #" + i);
            }
            if (styleCount > 0) {
                this.styleData = Arrays.copyOfRange(data, p + stylesStart, p + size);
            }
        }

        static String decodeString(byte[] b, int pos, int end, boolean utf8) {
            if (utf8) {
                int[] r = readLen8(b, pos, end);
                if (r == null) return null;
                pos = r[1];
                int[] r2 = readLen8(b, pos, end);
                if (r2 == null) return null;
                pos = r2[1];
                int byteLen = r2[0];
                if (pos + byteLen > end) return null;
                return new String(b, pos, byteLen, StandardCharsets.UTF_8);
            } else {
                int[] r = readLen16(b, pos, end);
                if (r == null) return null;
                pos = r[1];
                int charLen = r[0];
                if (charLen < 0 || pos + charLen * 2 > end) return null;
                return new String(b, pos, charLen * 2, StandardCharsets.UTF_16LE);
            }
        }

        static int[] readLen8(byte[] b, int pos, int end) {
            if (pos >= end) return null;
            int v = b[pos++] & 0xFF;
            if ((v & 0x80) != 0) {
                if (pos >= end) return null;
                v = ((v & 0x7F) << 8) | (b[pos++] & 0xFF);
            }
            return new int[]{v, pos};
        }

        static int[] readLen16(byte[] b, int pos, int end) {
            if (pos + 2 > end) return null;
            int v = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8);
            pos += 2;
            if ((v & 0x8000) != 0) {
                if (pos + 2 > end) return null;
                int lo = (b[pos] & 0xFF) | ((b[pos + 1] & 0xFF) << 8);
                pos += 2;
                v = ((v & 0x7FFF) << 16) | lo;
            }
            return new int[]{v, pos};
        }

        String string(int idx) throws ToolException {
            if (idx == NO_INDEX) return null;
            if (idx >= 0 && idx < stringCount) return strings[idx];
            int e = idx - stringCount;
            if (e >= 0 && e < extraStrings.size()) return extraStrings.get(e);
            throw new ToolException("Bad string index " + idx + " (count=" + (stringCount + extraStrings.size()) + ")");
        }

        int indexOf(String s) {
            for (int i = 0; i < stringCount; i++) if (strings[i].equals(s)) return i;
            for (int i = 0; i < extraStrings.size(); i++) if (extraStrings.get(i).equals(s)) return stringCount + i;
            return -1;
        }

        int intern(String s) {
            int idx = indexOf(s);
            if (idx >= 0) return idx;
            extraStrings.add(s);
            return stringCount + extraStrings.size() - 1;
        }

        String attrNameStr(Node n, int i) throws ToolException {
            return string(n.attrName[i]);
        }

        Integer findAttr(Node n, String attrName, Integer nsIdx) throws ToolException {
            for (int i = 0; i < n.attrCount; i++) {
                if (attrName.equals(attrNameStr(n, i))) {
                    if (nsIdx == null || n.attrNs[i] == nsIdx) return i;
                }
            }
            return null;
        }

        String attrStringValue(Node n, int i) throws ToolException {
            if (n.attrType[i] != TYPE_STRING) return null;
            return string(n.attrData[i]);
        }

        void setAttrString(Node n, int i, String value) throws ToolException {
            int idx = intern(value);
            n.attrRaw[i] = idx;
            n.attrData[i] = idx;
            int p = 16 + n.attrStart + i * n.attrSize;
            putU32(n.raw, p + 8, idx);
            putU32(n.raw, p + 16, idx);
        }

        void validate() throws ToolException {
            // Validate only the original pool during parse; after edits parse() re-validates the serialized bytes.
            for (Node n : nodes) {
                if (n.isStart() || n.isEnd()) string(n.nameIdx);
                if (n.ns != NO_INDEX) string(n.ns);
                if (n.isStart()) {
                    for (int i = 0; i < n.attrCount; i++) {
                        string(n.attrName[i]);
                        if (n.attrNs[i] != NO_INDEX) string(n.attrNs[i]);
                        if (n.attrType[i] == TYPE_STRING) string(n.attrData[i]);
                        if (n.attrRaw[i] != NO_INDEX) string(n.attrRaw[i]);
                    }
                }
            }
            if (nodes.isEmpty()) throw new ToolException("No XML element chunks");
            ArrayList<Node> stack = new ArrayList<>();
            int roots = 0;
            for (Node n : nodes) {
                if (n.isStart()) {
                    if (roots > 0 && stack.isEmpty()) throw new ToolException("More than one root element");
                    stack.add(n);
                    if (stack.size() == 1) roots++;
                } else if (n.isEnd()) {
                    if (stack.isEmpty()) throw new ToolException("Unmatched END_ELEMENT " + n.name + " at " + n.offset);
                    Node open = stack.remove(stack.size() - 1);
                    if (!open.name.equals(n.name) || open.nameIdx != n.nameIdx) {
                        throw new ToolException("Mismatched END_ELEMENT " + n.name + " for START " + open.name + " at " + n.offset);
                    }
                }
            }
            if (!stack.isEmpty()) throw new ToolException("Unclosed element(s): " + stack.get(stack.size() - 1).name);
            if (roots != 1) throw new ToolException("Expected exactly one root element, got " + roots);
            int nameIdx = indexOf("name");
            int androidNsIdx = indexOf(ANDROID_NS);
            if (nameIdx >= 0 && androidNsIdx >= 0) {
                if (nameIdx < resourceIds.length && resourceIds[nameIdx] != ATTR_ID_NAME) {
                    throw new ToolException("Resource map mismatch for 'name': 0x" + Integer.toHexString(resourceIds[nameIdx]));
                }
                for (Node n : nodes) {
                    if (!n.isStart()) continue;
                    for (int i = 0; i < n.attrCount; i++) {
                        if (n.attrNs[i] == androidNsIdx && n.attrName[i] >= resourceIds.length) {
                            throw new ToolException("android attribute '" + string(n.attrName[i]) + "' is outside resource map ("
                                    + resourceIds.length + " entries) at chunk " + n.offset);
                        }
                    }
                }
            }
        }

        String manifestPackage() throws ToolException {
            Node root = rootManifest();
            Integer idx = findAttr(root, "package", NO_INDEX);
            if (idx == null) return null;
            return attrStringValue(root, idx);
        }

        Node rootManifest() throws ToolException {
            for (Node n : nodes) {
                if (n.isStart() && "manifest".equals(n.name)) return n;
            }
            throw new ToolException("<manifest> root not found");
        }

        void renamePackage(String oldPkg, String newPkg) throws ToolException {
            Node root = rootManifest();
            Integer idx = findAttr(root, "package", NO_INDEX);
            if (idx == null) throw new ToolException("<manifest package> attribute not found");
            if (root.attrType[idx] != TYPE_STRING) throw new ToolException("<manifest package> is not a string");
            String cur = attrStringValue(root, idx);
            if (newPkg.equals(cur)) {
                System.out.println("[pkg] manifest package is already " + newPkg);
                return;
            }
            if (!oldPkg.equals(cur)) throw new ToolException("Unexpected manifest package '" + cur + "' (expected " + oldPkg + ")");
            setAttrString(root, idx, newPkg);
            System.out.println("[pkg] manifest package: " + cur + " -> " + newPkg);
        }

        String rewriteAuthorities(String value, String oldPkg, String newPkg) {
            String[] parts = value.split(";", -1);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(';');
                sb.append(rewriteOneAuthority(parts[i], oldPkg, newPkg));
            }
            return sb.toString();
        }

        static String rewriteOneAuthority(String t, String oldPkg, String newPkg) {
            if (t.equals(oldPkg)) return newPkg;
            if (t.startsWith(oldPkg + ".")) return newPkg + t.substring(oldPkg.length());
            if (t.endsWith("." + oldPkg)) return t.substring(0, t.length() - oldPkg.length()) + newPkg;
            return t;
        }

        void renameProviderAuthorities(String oldPkg, String newPkg) throws ToolException {
            int changed = 0;
            for (Node n : nodes) {
                if (!n.isStart() || !"provider".equals(n.name)) continue;
                for (int i = 0; i < n.attrCount; i++) {
                    if (!"authorities".equals(attrNameStr(n, i))) continue;
                    if (n.attrType[i] != TYPE_STRING) {
                        System.out.println("[auth] provider " + providerClassName(n) + ": authorities is non-string type=0x"
                                + Integer.toHexString(n.attrType[i]) + " (resource reference) - left untouched");
                        continue;
                    }
                    String cur = attrStringValue(n, i);
                    String next = rewriteAuthorities(cur, oldPkg, newPkg);
                    if (!next.equals(cur)) {
                        System.out.println("[auth] provider " + providerClassName(n) + ": " + cur + " -> " + next);
                        setAttrString(n, i, next);
                        changed++;
                    }
                }
            }
            System.out.println("[auth] provider authorities rewritten: " + changed);
        }

        String providerClassName(Node provider) throws ToolException {
            Integer idx = findAttr(provider, "name", indexOf(ANDROID_NS));
            if (idx == null) idx = findAttr(provider, "name", null);
            return idx == null ? "?" : String.valueOf(attrStringValue(provider, idx));
        }

        void printProviders() throws ToolException {
            for (Node n : nodes) {
                if (!n.isStart() || !"provider".equals(n.name)) continue;
                Integer idx = findAttr(n, "authorities", null);
                if (idx == null) continue;
                String val;
                if (n.attrType[idx] == TYPE_STRING) {
                    val = attrStringValue(n, idx);
                } else if (n.attrType[idx] == TYPE_REFERENCE) {
                    val = String.format("@0x%08x", n.attrData[idx]);
                } else {
                    val = "type=0x" + Integer.toHexString(n.attrType[idx]);
                }
                System.out.println("  provider " + providerClassName(n) + " authorities=" + val);
            }
        }

        void assertManifestPackage(String expected) throws ToolException {
            String cur = manifestPackage();
            if (!expected.equals(cur)) throw new ToolException("Manifest package is '" + cur + "', expected '" + expected + "'");
        }

        void assertNoLegacyAuthorities(String oldPkg, String newPkg) throws ToolException {
            for (Node n : nodes) {
                if (!n.isStart() || !"provider".equals(n.name)) continue;
                for (int i = 0; i < n.attrCount; i++) {
                    if (!"authorities".equals(attrNameStr(n, i))) continue;
                    if (n.attrType[i] != TYPE_STRING) continue; // resource reference, checked separately
                    String val = attrStringValue(n, i);
                    for (String t : val.split(";", -1)) {
                        boolean legacy = t.equals(oldPkg) || t.startsWith(oldPkg + ".") || t.endsWith("." + oldPkg);
                        if (legacy) {
                            throw new ToolException("Provider " + providerClassName(n) + " still has legacy authority '" + t + "'");
                        }
                    }
                }
            }
        }

        static boolean isPermissionDeclTag(String name) {
            return "permission".equals(name) || "permission-group".equals(name) || "permission-tree".equals(name);
        }

        static boolean isOwnedPermissionName(String permName, String pkg) {
            return permName.equals(pkg) || permName.startsWith(pkg + ".");
        }

        /**
         * Removes declared <permission>/<permission-group>/<permission-tree> elements whose name is not
         * inside the new package namespace. In the original manifest these are com.yandex.* permission names
         * declared by other Yandex apps (e.g. ru.yandex.yandexmaps owns com.yandex.permission.READ_CREDENTIALS),
         * which makes PackageManager reject the renamed app with INSTALL_FAILED_DUPLICATE_PERMISSION.
         * <uses-permission> elements are intentionally left untouched: requesting a foreign/unknown permission
         * is legal and never blocks installation.
         */
        void removeForeignPermissionDeclarations(String newPkg) throws ToolException {
            int androidNs = indexOf(ANDROID_NS);
            List<int[]> ranges = new ArrayList<>();
            List<String> removed = new ArrayList<>();
            int i = 0;
            while (i < nodes.size()) {
                Node n = nodes.get(i);
                if (!n.isStart() || !isPermissionDeclTag(n.name)) { i++; continue; }
                Integer idx = findAttr(n, "name", androidNs);
                if (idx == null) idx = findAttr(n, "name", null);
                if (idx == null) {
                    System.out.println("[perm] <" + n.name + "> without android:name - kept");
                    i++;
                    continue;
                }
                if (n.attrType[idx] != TYPE_STRING) {
                    System.out.println("[perm] <" + n.name + "> has non-string name (type=0x"
                            + Integer.toHexString(n.attrType[idx]) + ") - kept");
                    i++;
                    continue;
                }
                String permName = attrStringValue(n, idx);
                if (isOwnedPermissionName(permName, newPkg)) {
                    System.out.println("[perm] <" + n.name + "> " + permName + " is inside " + newPkg + " namespace - kept");
                    i++;
                    continue;
                }
                int endIdx = findMatchingEnd(i);
                ranges.add(new int[]{i, endIdx});
                removed.add("<" + n.name + "> " + permName);
                i = endIdx + 1;
            }
            for (int r = ranges.size() - 1; r >= 0; r--) {
                int[] range = ranges.get(r);
                nodes.subList(range[0], range[1] + 1).clear();
            }
            for (String s : removed) System.out.println("[perm] removed foreign declaration " + s);
            System.out.println("[perm] foreign permission declarations removed: " + removed.size());
        }

        void assertNoForeignPermissionDeclarations(String newPkg) throws ToolException {
            int androidNs = indexOf(ANDROID_NS);
            int count = 0;
            for (Node n : nodes) {
                if (!n.isStart() || !isPermissionDeclTag(n.name)) continue;
                count++;
                Integer idx = findAttr(n, "name", androidNs);
                if (idx == null) idx = findAttr(n, "name", null);
                if (idx == null || n.attrType[idx] != TYPE_STRING) {
                    throw new ToolException("Permission declaration <" + n.name + "> has no string name");
                }
                String permName = attrStringValue(n, idx);
                if (!isOwnedPermissionName(permName, newPkg)) {
                    throw new ToolException("Foreign permission declaration remains: <" + n.name + "> " + permName);
                }
            }
            System.out.println("[verify] declared permissions: " + count + " (all owned by " + newPkg + ")");
        }

        void printDeclaredPermissions() throws ToolException {
            int androidNs = indexOf(ANDROID_NS);
            int count = 0;
            for (Node n : nodes) {
                if (!n.isStart() || !isPermissionDeclTag(n.name)) continue;
                Integer idx = findAttr(n, "name", androidNs);
                if (idx == null) idx = findAttr(n, "name", null);
                String val = (idx != null && n.attrType[idx] == TYPE_STRING) ? attrStringValue(n, idx) : "?";
                System.out.println("  declared <" + n.name + "> name=" + val);
                count++;
            }
            if (count == 0) System.out.println("  declared permissions: none");
        }

        int findServiceStart(String serviceClass) throws ToolException {
            int androidNs = indexOf(ANDROID_NS);
            int nameAttr = indexOf("name");
            List<Integer> found = new ArrayList<>();
            for (int i = 0; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                if (!n.isStart() || !"service".equals(n.name)) continue;
                for (int a = 0; a < n.attrCount; a++) {
                    if (n.attrName[a] == nameAttr && n.attrNs[a] == androidNs
                            && n.attrType[a] == TYPE_STRING && serviceClass.equals(attrStringValue(n, a))) {
                        found.add(i);
                        break;
                    }
                }
            }
            if (found.size() != 1) {
                throw new ToolException("Expected exactly 1 service " + serviceClass + ", found " + found.size());
            }
            return found.get(0);
        }

        int findMatchingEnd(int startIdx) throws ToolException {
            int depth = 0;
            for (int i = startIdx; i < nodes.size(); i++) {
                Node n = nodes.get(i);
                if (n.isStart()) depth++;
                else if (n.isEnd()) {
                    depth--;
                    if (depth == 0) return i;
                }
            }
            throw new ToolException("Service end tag not found for start chunk at index " + startIdx);
        }

        /** Returns list of intent-filter action lists directly under the service. */
        List<List<String>> serviceFilters(int startIdx, int endIdx) throws ToolException {
            List<List<String>> filters = new ArrayList<>();
            int androidNs = indexOf(ANDROID_NS);
            int nameAttr = indexOf("name");
            int depth = 0;
            List<String> current = null;
            for (int i = startIdx; i <= endIdx; i++) {
                Node n = nodes.get(i);
                if (n.isStart()) {
                    depth++;
                    if (depth == 2 && "intent-filter".equals(n.name)) {
                        current = new ArrayList<>();
                    } else if (depth == 3 && "action".equals(n.name) && current != null) {
                        for (int a = 0; a < n.attrCount; a++) {
                            if (n.attrName[a] == nameAttr && n.attrNs[a] == androidNs && n.attrType[a] == TYPE_STRING) {
                                current.add(attrStringValue(n, a));
                            }
                        }
                    }
                } else if (n.isEnd()) {
                    if (depth == 2 && "intent-filter".equals(n.name) && current != null) {
                        filters.add(current);
                        current = null;
                    }
                    depth--;
                }
            }
            return filters;
        }

        void ensureServiceAction(String serviceClass, String action) throws ToolException {
            int startIdx = findServiceStart(serviceClass);
            int endIdx = findMatchingEnd(startIdx);
            List<List<String>> filters = serviceFilters(startIdx, endIdx);
            int matches = 0;
            boolean dedicated = false;
            for (List<String> f : filters) {
                int c = 0;
                for (String a : f) if (action.equals(a)) c++;
                matches += c;
                if (c == 1 && f.size() == 1) dedicated = true;
            }
            if (matches > 1) throw new ToolException("Action '" + action + "' already occurs " + matches + " times on service " + serviceClass);
            if (matches == 1) {
                if (!dedicated) throw new ToolException("Action '" + action + "' exists on service but not in its own dedicated intent-filter");
                System.out.println("[action] already present on service; nothing to insert");
                return;
            }
            int androidNs = indexOf(ANDROID_NS);
            int nameAttr = indexOf("name");
            if (androidNs < 0 || nameAttr < 0) throw new ToolException("Required strings (android ns / name) not found in string pool");
            if (nameAttr >= resourceIds.length || resourceIds[nameAttr] != ATTR_ID_NAME) {
                throw new ToolException("Resource map does not map 'name' to android:name");
            }
            int filterIdx = intern("intent-filter");
            int actionIdx = intern("action");
            int actionStrIdx = intern(action);
            Node service = nodes.get(startIdx);
            int line = service.line;

            byte[] startFilter = buildStartElement(line, filterIdx, new int[0]);
            byte[] startAction = buildStartElement(line, actionIdx, new int[]{androidNs, nameAttr, actionStrIdx});
            byte[] endAction = buildEndElement(line, actionIdx);
            byte[] endFilter = buildEndElement(line, filterIdx);

            nodes.add(endIdx, rawNode(endFilter));
            nodes.add(endIdx, rawNode(endAction));
            nodes.add(endIdx, rawNode(startAction));
            nodes.add(endIdx, rawNode(startFilter));
            System.out.println("[action] inserted dedicated intent-filter with action '" + action + "' into " + serviceClass);
        }

        static Node rawNode(byte[] raw) {
            Node n = new Node();
            n.type = (raw[0] & 0xFF) | ((raw[1] & 0xFF) << 8);
            n.raw = raw;
            return n;
        }

        static byte[] buildStartElement(int line, int nameIdx, int[] attrTriples) {
            int attrCount = attrTriples.length / 3;
            int size = 16 + 20 + attrCount * 20;
            ByteBuffer b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
            b.putShort((short) CHUNK_START_ELEMENT);
            b.putShort((short) 16);
            b.putInt(size);
            b.putInt(line);
            b.putInt(NO_INDEX);
            b.putInt(NO_INDEX);
            b.putInt(nameIdx);
            b.putShort((short) 20);
            b.putShort((short) 20);
            b.putShort((short) attrCount);
            b.putShort((short) 0);
            b.putShort((short) 0);
            b.putShort((short) 0);
            for (int i = 0; i < attrCount; i++) {
                int ans = attrTriples[i * 3];
                int aname = attrTriples[i * 3 + 1];
                int aval = attrTriples[i * 3 + 2];
                b.putInt(ans);
                b.putInt(aname);
                b.putInt(aval);
                b.putShort((short) 8);
                b.put((byte) 0);
                b.put((byte) TYPE_STRING);
                b.putInt(aval);
            }
            return b.array();
        }

        static byte[] buildEndElement(int line, int nameIdx) {
            ByteBuffer b = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
            b.putShort((short) CHUNK_END_ELEMENT);
            b.putShort((short) 16);
            b.putInt(24);
            b.putInt(line);
            b.putInt(NO_INDEX);
            b.putInt(NO_INDEX);
            b.putInt(nameIdx);
            return b.array();
        }

        void assertServiceAction(String serviceClass, String action) throws ToolException {
            int startIdx = findServiceStart(serviceClass);
            int endIdx = findMatchingEnd(startIdx);
            List<List<String>> filters = serviceFilters(startIdx, endIdx);
            int matches = 0;
            boolean dedicated = false;
            List<String> flat = new ArrayList<>();
            for (List<String> f : filters) {
                flat.add("[" + String.join(",", f) + "]");
                int c = 0;
                for (String a : f) if (action.equals(a)) c++;
                matches += c;
                if (c == 1 && f.size() == 1) dedicated = true;
            }
            if (matches != 1) throw new ToolException("Expected exactly one action '" + action + "' on service, found " + matches);
            if (!dedicated) throw new ToolException("Action '" + action + "' is not in its own dedicated intent-filter");
            // global count across whole manifest must be 1
            int global = 0;
            int androidNs = indexOf(ANDROID_NS);
            int nameAttr = indexOf("name");
            for (Node n : nodes) {
                if (!n.isStart() || !"action".equals(n.name)) continue;
                for (int a = 0; a < n.attrCount; a++) {
                    if (n.attrName[a] == nameAttr && n.attrNs[a] == androidNs && n.attrType[a] == TYPE_STRING
                            && action.equals(attrStringValue(n, a))) global++;
                }
            }
            if (global != 1) throw new ToolException("Action '" + action + "' occurs " + global + " times in manifest (expected 1)");
            for (String required : new String[]{"androidx.media3.session.MediaLibraryService", "android.media.browse.MediaBrowserService"}) {
                boolean found = false;
                for (List<String> f : filters) if (f.contains(required)) found = true;
                if (!found) throw new ToolException("Original action missing on service: " + required);
            }
            Node sc = nodes.get(startIdx);
            int exportedIdx = indexOf("exported");
            int fgsIdx = indexOf("foregroundServiceType");
            boolean exportedTrue = false;
            boolean fgsMedia = false;
            for (int a = 0; a < sc.attrCount; a++) {
                if (sc.attrName[a] == exportedIdx && sc.attrNs[a] == androidNs
                        && sc.attrType[a] == TYPE_INT_BOOLEAN && sc.attrData[a] != 0) exportedTrue = true;
                if (sc.attrName[a] == fgsIdx && sc.attrNs[a] == androidNs
                        && (sc.attrType[a] == TYPE_INT_DEC || sc.attrType[a] == TYPE_INT_HEX) && sc.attrData[a] == 2) fgsMedia = true;
            }
            if (!exportedTrue || !fgsMedia) {
                throw new ToolException("Service attributes unexpected: exported=" + exportedTrue + " fgsMediaPlayback=" + fgsMedia);
            }
            System.out.println("[verify] service intent-filters: " + String.join(" ", flat));
            System.out.println("[verify] service exported=true foregroundServiceType=mediaPlayback; action '" + action + "' unique");
        }

        byte[] serialize() throws ToolException {
            // Encode appended strings.
            ByteArrayOutputStream extra = new ByteArrayOutputStream();
            int[] newOffsets = new int[extraStrings.size()];
            int extraCursor = 0;
            for (int i = 0; i < extraStrings.size(); i++) {
                newOffsets[i] = oldStringData.length + extraCursor;
                byte[] enc = encodeString(extraStrings.get(i), utf8);
                extra.write(enc, 0, enc.length);
                extraCursor += enc.length;
            }
            int newCount = stringCount + extraStrings.size();
            long tableEnd = (long) spHeaderSize + 4L * (newCount + styleCount) + tableGap;
            if (tableEnd > Integer.MAX_VALUE) throw new ToolException("String pool too large");
            int newStringsStart = (int) tableEnd;
            int combinedLen = oldStringData.length + extraCursor;
            int paddedLen = align4(combinedLen);
            int newStylesStart = styleCount > 0 ? newStringsStart + paddedLen : 0;
            int newSpSize = newStringsStart + paddedLen + styleData.length;
            if ((newSpSize & 3) != 0) throw new ToolException("Internal error: new string pool not 4-byte aligned");

            ByteBuffer sp = ByteBuffer.allocate(newSpSize).order(ByteOrder.LITTLE_ENDIAN);
            sp.putShort((short) CHUNK_STRING_POOL);
            sp.putShort((short) spHeaderSize);
            sp.putInt(newSpSize);
            sp.putInt(newCount);
            sp.putInt(styleCount);
            sp.putInt(flags);
            sp.putInt(newStringsStart);
            sp.putInt(newStylesStart);
            for (int off : stringOffsets) sp.putInt(off);
            for (int off : newOffsets) sp.putInt(off);
            for (int off : styleOffsets) sp.putInt(off);
            sp.position(sp.position() + tableGap);
            if (sp.position() != newStringsStart) throw new ToolException("Internal error: stringsStart mismatch");
            sp.put(oldStringData);
            sp.put(extra.toByteArray());
            while (sp.position() < newStringsStart + paddedLen) sp.put((byte) 0);
            sp.put(styleData);
            if (sp.position() != newSpSize) throw new ToolException("Internal error: string pool size mismatch");

            int total = 8 + newSpSize + resourceMapRaw.length;
            for (Node n : nodes) total += n.raw.length;
            ByteArrayOutputStream out = new ByteArrayOutputStream(total + 64);
            writeU16(out, CHUNK_XML);
            writeU16(out, 8);
            writeU32(out, total);
            out.write(sp.array(), 0, sp.array().length);
            out.write(resourceMapRaw, 0, resourceMapRaw.length);
            for (Node n : nodes) out.write(n.raw, 0, n.raw.length);
            byte[] result = out.toByteArray();
            if (result.length != total) throw new ToolException("Internal error: assembled AXML length mismatch (" + result.length + " vs " + total + ")");
            return result;
        }

        static byte[] encodeString(String s, boolean utf8) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            if (utf8) {
                byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
                writeLen8(o, s.length());
                writeLen8(o, bytes.length);
                o.write(bytes, 0, bytes.length);
                o.write(0);
            } else {
                byte[] bytes = s.getBytes(StandardCharsets.UTF_16LE);
                int units = bytes.length / 2;
                if (units > 0x7FFF) {
                    writeU16(o, ((units >> 16) & 0x7FFF) | 0x8000);
                    writeU16(o, units & 0xFFFF);
                } else {
                    writeU16(o, units);
                }
                o.write(bytes, 0, bytes.length);
                writeU16(o, 0);
            }
            return o.toByteArray();
        }

        static void writeLen8(ByteArrayOutputStream o, int len) {
            if (len > 0x7F) {
                o.write(((len >> 8) & 0x7F) | 0x80);
                o.write(len & 0xFF);
            } else {
                o.write(len);
            }
        }
    }

    // ================================================================== raw zip

    static final class RawZip {
        byte[] bytes;
        List<Entry> entries = new ArrayList<>();
        byte[] comment = new byte[0];

        static final class Entry {
            byte[] centralRaw;
            String name;
            int flags, method, versionNeeded, versionMadeBy, modTime, modDate, intAttr, diskStart;
            long crc, compSize, uncompSize, extAttr, localOffset;
            byte[] centralName, centralExtra, centralComment;
            int localFlags;
            byte[] localHeader;
            byte[] localExtra;
            long localDataOffset;
            byte[] rawData;
        }

        static RawZip parse(byte[] b) throws ToolException {
            RawZip z = new RawZip();
            z.bytes = b;
            ByteBuffer bb = u(b);
            int eocd = -1;
            int min = Math.max(0, b.length - 22 - 65535);
            for (int p = b.length - 22; p >= min; p--) {
                if (bb.getInt(p) == 0x06054b50 && (bb.getShort(p + 20) & 0xFFFF) == b.length - p - 22) {
                    eocd = p;
                    break;
                }
            }
            if (eocd < 0) throw new ToolException("ZIP EOCD not found");
            int disk = bb.getShort(eocd + 4) & 0xFFFF;
            int cdDisk = bb.getShort(eocd + 6) & 0xFFFF;
            int entriesDisk = bb.getShort(eocd + 8) & 0xFFFF;
            int entriesTotal = bb.getShort(eocd + 10) & 0xFFFF;
            long cdSize = bb.getInt(eocd + 12) & 0xFFFFFFFFL;
            long cdOffset = bb.getInt(eocd + 16) & 0xFFFFFFFFL;
            int commentLen = bb.getShort(eocd + 20) & 0xFFFF;
            if (disk != 0 || cdDisk != 0 || entriesDisk != entriesTotal) throw new ToolException("Multi-disk ZIP is not supported");
            if (entriesTotal == 0xFFFF || entriesDisk == 0xFFFF || cdOffset == 0xFFFFFFFFL || cdSize == 0xFFFFFFFFL) {
                throw new ToolException("ZIP64 is not supported");
            }
            if (cdOffset + cdSize > eocd) throw new ToolException("Central directory exceeds EOCD position");
            z.comment = Arrays.copyOfRange(b, eocd + 22, eocd + 22 + commentLen);
            int p = (int) cdOffset;
            for (int i = 0; i < entriesTotal; i++) {
                if (p + 46 > eocd || bb.getInt(p) != 0x02014b50) throw new ToolException("Bad central directory entry at " + p);
                Entry e = new Entry();
                e.versionMadeBy = bb.getShort(p + 4) & 0xFFFF;
                e.versionNeeded = bb.getShort(p + 6) & 0xFFFF;
                e.flags = bb.getShort(p + 8) & 0xFFFF;
                e.method = bb.getShort(p + 10) & 0xFFFF;
                e.modTime = bb.getShort(p + 12) & 0xFFFF;
                e.modDate = bb.getShort(p + 14) & 0xFFFF;
                e.crc = bb.getInt(p + 16) & 0xFFFFFFFFL;
                e.compSize = bb.getInt(p + 20) & 0xFFFFFFFFL;
                e.uncompSize = bb.getInt(p + 24) & 0xFFFFFFFFL;
                int nameLen = bb.getShort(p + 28) & 0xFFFF;
                int extraLen = bb.getShort(p + 30) & 0xFFFF;
                int cLen = bb.getShort(p + 32) & 0xFFFF;
                e.diskStart = bb.getShort(p + 34) & 0xFFFF;
                e.intAttr = bb.getShort(p + 36) & 0xFFFF;
                e.extAttr = bb.getInt(p + 38) & 0xFFFFFFFFL;
                e.localOffset = bb.getInt(p + 42) & 0xFFFFFFFFL;
                int total = 46 + nameLen + extraLen + cLen;
                if (p + total > eocd) throw new ToolException("Central directory entry exceeds bounds");
                e.centralRaw = Arrays.copyOfRange(b, p, p + total);
                e.centralName = Arrays.copyOfRange(b, p + 46, p + 46 + nameLen);
                e.centralExtra = Arrays.copyOfRange(b, p + 46 + nameLen, p + 46 + nameLen + extraLen);
                e.centralComment = Arrays.copyOfRange(b, p + 46 + nameLen + extraLen, p + total);
                e.name = new String(e.centralName, (e.flags & 0x0800) != 0 ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1);
                if (e.compSize == 0xFFFFFFFFL || e.uncompSize == 0xFFFFFFFFL || e.localOffset == 0xFFFFFFFFL) {
                    throw new ToolException("ZIP64 entry not supported: " + e.name);
                }
                if (e.diskStart != 0) throw new ToolException("Multi-disk entry not supported: " + e.name);
                if (e.localOffset + 30 > b.length) throw new ToolException("Local header out of bounds: " + e.name);
                int lp = (int) e.localOffset;
                if (bb.getInt(lp) != 0x04034b50) throw new ToolException("Bad local header signature: " + e.name);
                e.localFlags = bb.getShort(lp + 6) & 0xFFFF;
                int lMethod = bb.getShort(lp + 8) & 0xFFFF;
                int lNameLen = bb.getShort(lp + 26) & 0xFFFF;
                int lExtraLen = bb.getShort(lp + 28) & 0xFFFF;
                if (lNameLen != nameLen || lMethod != e.method) throw new ToolException("Local/central header mismatch: " + e.name);
                if ((e.localFlags & 0x08) != 0 || (e.flags & 0x08) != 0) {
                    throw new ToolException("Data descriptor entries are not supported: " + e.name);
                }
                byte[] localName = Arrays.copyOfRange(b, lp + 30, lp + 30 + lNameLen);
                if (!Arrays.equals(localName, e.centralName)) throw new ToolException("Local/central name mismatch: " + e.name);
                e.localExtra = Arrays.copyOfRange(b, lp + 30 + lNameLen, lp + 30 + lNameLen + lExtraLen);
                e.localHeader = Arrays.copyOfRange(b, lp, lp + 30 + lNameLen + lExtraLen);
                e.localDataOffset = lp + 30 + lNameLen + lExtraLen;
                if (e.localDataOffset + e.compSize > b.length) throw new ToolException("Entry data out of bounds: " + e.name);
                e.rawData = Arrays.copyOfRange(b, (int) e.localDataOffset, (int) (e.localDataOffset + e.compSize));
                z.entries.add(e);
                p += total;
            }
            if (p != cdOffset + cdSize) throw new ToolException("Central directory size mismatch");
            return z;
        }

        Entry find(String name) {
            for (Entry e : entries) if (e.name.equals(name)) return e;
            return null;
        }

        byte[] extract(Entry e) throws ToolException {
            if (e.compSize > Integer.MAX_VALUE - 8 || e.uncompSize > Integer.MAX_VALUE - 8) {
                throw new ToolException("Entry too large: " + e.name);
            }
            if (e.method == 0) {
                byte[] out = Arrays.copyOf(e.rawData, e.rawData.length);
                if (out.length != e.uncompSize) throw new ToolException("Stored size mismatch: " + e.name);
                return out;
            } else if (e.method == 8) {
                return inflate(e.rawData, e.uncompSize, e.name);
            } else {
                throw new ToolException("Unsupported compression method " + e.method + " for " + e.name);
            }
        }
    }
}
