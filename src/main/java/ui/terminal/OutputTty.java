package ui.terminal;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.TtyConnector;
import com.pty4j.PtyProcess;
import com.pty4j.WinSize;

import java.awt.Color;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Das Ausgabe-Terminal: zeigt IDE-Meldungen und die Ausgabe des laufenden Programms.
 * Tastatureingaben gehen an das laufende Programm.
 */
public class OutputTty implements TtyConnector {

    /** Ein gestarteter Prozess und der Thread, der seine Ausgabe liest. */
    public record Run(Process process, Thread reader) {}

    private static final Pattern DEPRECATION_NOTE = Pattern.compile(
        "(?m)^(Hinweis|Note):.*(veraltete API|deprecated API|-Xlint:deprecation).*\\r?\\n");

    private final BlockingQueue<String> queue = new LinkedBlockingQueue<>();
    private String pending = "";
    private int pendingPos;
    private volatile PtyProcess process;
    private volatile int cols = 120;
    private volatile int rows = 30;
    private volatile boolean closed;

    /** IDE-Meldung in Farbe ausgeben. Weiß wird zur Standardfarbe (für helle Themes). */
    void print(String msg, Color color) {
        String text = msg.replace("\r\n", "\n").replace("\n", "\r\n");
        if (color != null && !Color.WHITE.equals(color)) {
            text = "\u001b[38;2;" + color.getRed() + ";" + color.getGreen() + ";" + color.getBlue() + "m"
                + text + "\u001b[0m";
        }
        queue.add(text);
    }

    void clear() {
        queue.add("\u001b[3J\u001b[2J\u001b[H");
    }

    public boolean isRunning() {
        PtyProcess p = process;
        return p != null && p.isAlive();
    }

    /**
     * Startet einen Befehl, ein noch laufender wird beendet.
     * @param onOutput erhält zusätzlich die rohe Ausgabe (darf null sein)
     */
    public synchronized Run start(String command, File dir, Consumer<String> onOutput) throws IOException {
        Pty.kill(process);
        if (Pty.WINDOWS) {
            // ConPTY adressiert den Bildschirm absolut: alten Inhalt in den Verlauf schieben
            queue.add("\r\n".repeat(rows) + "\u001b[H");
        }
        PtyProcess p = Pty.command(command, dir, cols, rows);
        process = p;

        Thread reader = new Thread(() -> {
            char[] buf = new char[4096];
            try (Reader in = new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    String chunk = DEPRECATION_NOTE.matcher(new String(buf, 0, n)).replaceAll("");
                    if (onOutput != null) onOutput.accept(chunk);
                    // Bremst Endlosschleifen, damit der Speicher nicht vollläuft
                    while (queue.size() > 200 && !closed) Thread.sleep(2);
                    if (process == p) queue.add(chunk);
                }
            } catch (IOException e) {
                // Linux meldet beim Ende des PTY einen I/O-Fehler statt EOF
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "thide-output");
        reader.setDaemon(true);
        reader.start();
        return new Run(p, reader);
    }

    @Override public int read(char[] buf, int offset, int length) throws IOException {
        while (pendingPos >= pending.length()) {
            if (closed) return -1;
            try {
                pending = queue.take();
                pendingPos = 0;
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
        }
        int n = Math.min(length, pending.length() - pendingPos);
        pending.getChars(pendingPos, pendingPos + n, buf, offset);
        pendingPos += n;
        return n;
    }

    @Override public void write(byte[] bytes) throws IOException {
        PtyProcess p = process;
        if (p == null || !p.isAlive()) return;
        p.getOutputStream().write(bytes);
        p.getOutputStream().flush();
    }

    @Override public void write(String s) throws IOException {
        write(s.getBytes(StandardCharsets.UTF_8));
    }

    @Override public void resize(TermSize size) {
        cols = size.getColumns();
        rows = size.getRows();
        PtyProcess p = process;
        if (p != null && p.isAlive()) p.setWinSize(new WinSize(cols, rows));
    }

    @Override public boolean ready() { return pendingPos < pending.length() || !queue.isEmpty(); }
    @Override public boolean isConnected() { return !closed; }
    @Override public int waitFor() { return 0; }
    @Override public String getName() { return "Ausgabe"; }

    @Override public void close() {
        closed = true;
        Pty.kill(process);
        queue.add("");
    }
}
