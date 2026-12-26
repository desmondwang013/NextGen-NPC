import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.Prototype;

/** Compiles each mod Lua file with the game's own Kahlua compiler and counts the locals each main chunk declares in all.
 *
 *  Why the count (2026-12-08): in the game, Kahlua stops at 200 locals for the main chunk counting EVERY local it ever
 *  declares, do-blocks included (they do not give the slots back there), while this compiler outside the game still
 *  accepts the file. LLMNPC_Work.lua declared 226: the game logged one SEVERE line at load, LLMNPC_Work stayed nil and
 *  no job (drop, barricade, gardening...) ran. Keep big sections inside a function (Work.lua's section()), not a do-block.
 *
 *  build: javac -cp projectzomboid.jar -d %TEMP%\luacheck LuaCheck.java
 *  run:   java -cp "projectzomboid.jar;%TEMP%\luacheck" LuaCheck game/LLMNPC/42/media/lua
 */
public class LuaCheck {
    static final int LIMIT = 200, WARN = 190;

    public static void main(String[] args) throws Exception {
        int bad = 0, n = 0;
        try (var files = Files.walk(Paths.get(args[0]))) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".lua"))::iterator) {
                n++;
                try (Reader r = new InputStreamReader(new FileInputStream(p.toFile()), StandardCharsets.UTF_8)) {
                    LuaCompiler.rewriteEvents = true;   // as the game loads mod files (LuaManager.RunLuaInternal)
                    Prototype main = LuaCompiler.loadis(r, p.getFileName().toString(), null).prototype;
                    int locals = 0;
                    if (main.locvars != null) for (String s : main.locvars) if (s != null) locals++;
                    if (locals >= LIMIT) {
                        bad++;
                        System.out.println("FAIL " + p.getFileName() + ": main chunk declares " + locals + " locals (the game loads at most " + (LIMIT - 1) + ")");
                    } else if (locals >= WARN) {
                        System.out.println("warn " + p.getFileName() + ": main chunk declares " + locals + " locals, " + (LIMIT - 1 - locals) + " left");
                    }
                } catch (Throwable t) {
                    bad++;
                    System.out.println("FAIL " + p.getFileName() + ": " + t);
                }
            }
        }
        System.out.println(n + " files, " + bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
