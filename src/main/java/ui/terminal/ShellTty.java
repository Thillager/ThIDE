package ui.terminal;

import com.jediterm.core.util.TermSize;
import com.jediterm.terminal.TtyConnector;
import com.pty4j.PtyProcess;
import com.pty4j.WinSize;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/** Verbindet ein JediTerm-Widget direkt mit einer Shell. */
class ShellTty implements TtyConnector {

    final PtyProcess process;
    private final Reader reader;

    ShellTty(PtyProcess process) {
        this.process = process;
        this.reader = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8);
    }

    @Override public int read(char[] buf, int offset, int length) throws IOException {
        return reader.read(buf, offset, length);
    }

    @Override public void write(byte[] bytes) throws IOException {
        process.getOutputStream().write(bytes);
        process.getOutputStream().flush();
    }

    @Override public void write(String s) throws IOException {
        write(s.getBytes(StandardCharsets.UTF_8));
    }

    @Override public void resize(TermSize size) {
        if (process.isAlive()) process.setWinSize(new WinSize(size.getColumns(), size.getRows()));
    }

    @Override public boolean isConnected() { return process.isAlive(); }
    @Override public boolean ready() throws IOException { return reader.ready(); }
    @Override public int waitFor() throws InterruptedException { return process.waitFor(); }
    @Override public String getName() { return "Shell"; }
    @Override public void close() { Pty.kill(process); }
}
