// P0 compatibility probe for Lyrico-Plugins JavaScript sources.
//
// Goal: find out, WITHOUT an Android device and without touching app code,
// whether a given Rhino version can even parse the 17 plugin scripts, and
// whether the top-level evaluation succeeds against a stub host API.
//
// It is deliberately runnable as a single-file source launch:
//     java --source 17 -cp rhino.jar Compat.java <pluginsRoot> <engineLabel>
//
// Output is a Markdown table on stdout so CI can drop it into the job summary.

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;

public final class Compat {

    // Stub of the host API surface (Platform.*) as used by API 5 plugins.
    // Every method must exist so that top-level code does not blow up on
    // a missing property; behaviour is irrelevant for a parse test.
    private static final String PRELUDE =
        "var __s = function(){ return ''; };\n" +
        "var __n = function(){ return null; };\n" +
        "var __r = function(){ return { code: 0, message: '', headers: {}, body: '', bodyBase64: '' }; };\n" +
        "var Platform = {\n" +
        "  app: { getInfo: function(){ return {}; }, getUserAgent: function(){ return 'compat'; } },\n" +
        "  runtime: { getInfo: function(){ return {}; } },\n" +
        "  cache: { get: __n, set: function(){}, remove: function(){}, clear: function(){} },\n" +
        "  crypto: { md5: __s, aesEcbPkcs5EncryptBase64: __s, aesEcbPkcs5EncryptHex: __s, aesEcbPkcs5DecryptBase64ToText: __s },\n" +
        "  base64: { encodeText: __s, decodeText: __s, dropBytes: __s, decodeBytes: function(){ return []; },\n" +
        "            encodeBytes: __s, encodeUrlText: __s, decodeUrlText: __s,\n" +
        "            encodeUrlBytes: __s, decodeUrlBytes: function(){ return []; },\n" +
        "            toUrl: __s, fromUrl: __s },\n" +
        "  bytes: { xor: function(){ return []; }, xorBase64: __s },\n" +
        "  compression: { inflateBytesToText: __s, inflateBase64ToText: __s },\n" +
        "  http: { getText: __s, postText: __s, postBytes: __s, get: __r, post: __r, getBytes: __r, postBytesResponse: __r },\n" +
        "  xml: { getRootAttributes: function(){ return {}; }, findElements: function(){ return []; },\n" +
        "         replaceChildrenByAttr: __s, removeElements: __s },\n" +
        "  log: { debug: function(){}, warn: function(){}, error: function(){} },\n" +
        "  i18n: { t: function(k){ return String(k); } }\n" +
        "};\n" +
        // Legacy API 1-4 host object: a catch-all so that top-level references
        // do not explode. Proxy is unavailable on older Rhino, hence the try.
        "var Lyrico = (function(){\n" +
        "  try { return new Proxy({}, { get: function(){ return function(){ return ''; }; } }); }\n" +
        "  catch (e) { return {}; }\n" +
        "})();\n";

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        String label = args.length > 1 ? args[1] : "rhino";

        List<Path> plugins;
        try (Stream<Path> s = Files.list(root)) {
            plugins = s.filter(Files::isDirectory)
                .filter(p -> Files.exists(p.resolve("manifest.json")))
                .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                .collect(Collectors.toList());
        }

        System.out.println("### " + label);
        System.out.println();
        System.out.println("| plugin | api | chars | syntax | eval | entry |");
        System.out.println("| --- | --- | --- | --- | --- | --- |");

        int ok = 0;
        for (Path plugin : plugins) {
            String name = plugin.getFileName().toString();
            int api = readApiVersion(plugin.resolve("manifest.json"));
            String src;
            try {
                src = assemble(plugin);
            } catch (Exception e) {
                System.out.println("| " + name + " | " + api + " | - | MISSING | - | - |");
                continue;
            }

            String syntax;
            String eval = "-";
            String entry = "-";
            boolean parsed = false;

            Context cx = Context.enter();
            try {
                cx.setLanguageVersion(Context.VERSION_ES6);
                cx.setOptimizationLevel(-1);
                // Mirror the production sandbox: no Java reflection reachable.
                cx.setClassShutter(className -> false);
                Scriptable scope = cx.initStandardObjects();

                cx.compileString(src, name + "/source.js", 1, null);
                syntax = "OK";
                parsed = true;

                try {
                    cx.evaluateString(scope, PRELUDE, "prelude", 1, null);
                    cx.evaluateString(scope, src, name + "/source.js", 1, null);
                    eval = "OK";
                } catch (Throwable t) {
                    eval = "ERR " + shortMsg(t);
                }

                List<String> found = new ArrayList<>();
                for (String fn : new String[] { "searchSongs", "getLyrics", "searchCovers" }) {
                    Object v = ScriptableObject.getProperty(scope, fn);
                    if (v instanceof Function) found.add(fn);
                }
                entry = found.isEmpty() ? "none" : String.join(",", found);
            } catch (Throwable t) {
                syntax = "FAIL " + shortMsg(t);
            } finally {
                Context.exit();
            }

            if (parsed) ok++;
            System.out.println("| " + name + " | " + api + " | " + src.length() + " | "
                + syntax + " | " + eval + " | " + entry + " |");
        }

        System.out.println();
        System.out.println("Parsed " + ok + " / " + plugins.size() + " under " + label + ".");
        System.out.println();
    }

    private static String assemble(Path plugin) throws Exception {
        StringBuilder sb = new StringBuilder();
        Path lib = plugin.resolve("lib");
        if (Files.isDirectory(lib)) {
            try (Stream<Path> s = Files.list(lib)) {
                for (Path f : s.filter(p -> p.toString().endsWith(".js"))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                        .collect(Collectors.toList())) {
                    sb.append(Files.readString(f, StandardCharsets.UTF_8)).append('\n');
                }
            }
        }
        // entry comes from manifest, but every plugin ships source.js
        sb.append(Files.readString(plugin.resolve("source.js"), StandardCharsets.UTF_8));
        return sb.toString();
    }

    private static int readApiVersion(Path manifest) {
        try {
            String t = Files.readString(manifest, StandardCharsets.UTF_8);
            int i = t.indexOf("\"apiVersion\"");
            if (i < 0) return -1;
            int colon = t.indexOf(':', i);
            int end = colon + 1;
            while (end < t.length() && !Character.isDigit(t.charAt(end))) end++;
            int start = end;
            while (end < t.length() && Character.isDigit(t.charAt(end))) end++;
            return start == end ? -1 : Integer.parseInt(t.substring(start, end));
        } catch (Exception e) {
            return -1;
        }
    }

    private static String shortMsg(Throwable t) {
        String m = t.getMessage();
        if (m == null) m = t.getClass().getSimpleName();
        m = m.replace("|", "/").replace("\n", " ").replace("\r", " ");
        if (m.length() > 110) m = m.substring(0, 110) + "...";
        return m;
    }
}
