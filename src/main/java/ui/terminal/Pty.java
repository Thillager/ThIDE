package ui.terminal;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Startet Prozesse in einem Pseudo-Terminal. */
public final class Pty {

    public static final boolean WINDOWS = System.getProperty("os.name").toLowerCase().contains("win");

    private Pty() {}

    /** Führt eine komplette Befehlszeile (mit &&, Anführungszeichen usw.) über die System-Shell aus. */
    static PtyProcess command(String command, File dir, int cols, int rows) throws IOException {
        Map<String, String> env = environment();
        if (WINDOWS) {
            // Über eine Variable, damit pty4j die Anführungszeichen im Befehl nicht mit \" maskiert.
            env.put("THIDE_CMD", command);
            return start(List.of("cmd.exe", "/d", "/c", "%THIDE_CMD%"), env, dir, cols, rows);
        }
        return start(List.of("bash", "-c", command), env, dir, cols, rows);
    }

    /** Interaktive Shell des Benutzers. */
    static PtyProcess shell(File dir, int cols, int rows) throws IOException {
        List<String> cmd;
        if (WINDOWS) {
            cmd = List.of("cmd.exe");
        } else {
            String shell = System.getenv("SHELL");
            if (shell == null || !new File(shell).canExecute()) shell = "/bin/bash";
            boolean mac = System.getProperty("os.name").toLowerCase().contains("mac");
            cmd = mac ? List.of(shell, "-l") : List.of(shell);
        }
        return start(cmd, environment(), dir, cols, rows);
    }

    private static Map<String, String> environment() {
        Map<String, String> env = new HashMap<>(System.getenv());
        if (!WINDOWS) {
            env.put("TERM", "xterm-256color");
            // Ohne Locale würde Java/Python Umlaute als '?' ausgeben
            if (env.get("LANG") == null && env.get("LC_ALL") == null) env.put("LANG", "C.UTF-8");
        }
        return env;
    }

    private static PtyProcess start(List<String> cmd, Map<String, String> env, File dir, int cols, int rows)
            throws IOException {
        File workDir = dir != null && dir.isDirectory() ? dir : new File(System.getProperty("user.home"));
        return new PtyProcessBuilder(cmd.toArray(String[]::new))
            .setEnvironment(env)
            .setDirectory(workDir.getAbsolutePath())
            .setInitialColumns(cols)
            .setInitialRows(rows)
            .setRedirectErrorStream(true)
            .setUseWinConPty(true)
            .start();
    }

    /** Beendet den Prozess samt aller Kindprozesse. */
    public static void kill(Process p) {
        if (p == null || !p.isAlive()) return;
        // PtyProcess unterstützt Process.descendants() nicht, daher über die PID
        List<ProcessHandle> children = ProcessHandle.of(p.pid())
            .map(h -> h.descendants().toList()).orElse(List.of());
        children.forEach(ProcessHandle::destroyForcibly);
        p.destroyForcibly();
    }
}
