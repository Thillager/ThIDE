package ui.terminal;

import com.jediterm.terminal.ui.JediTermWidget;
import config.Theme;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.IOException;

/** Hält die beiden Terminal-Widgets: Ausgabe und interaktive Shell. */
public class TerminalSession {

    private final TerminalSettings settings;
    private final Runnable onShellExit;
    private final OutputTty output = new OutputTty();
    private final JediTermWidget outputWidget;
    private final JPanel shellContainer = new JPanel(new BorderLayout());
    private JediTermWidget shellWidget;
    private ShellTty shell;
    private File directory;

    public TerminalSession(Theme theme, Runnable onShellExit) {
        this.settings = new TerminalSettings(theme);
        this.onShellExit = onShellExit;
        this.outputWidget = new JediTermWidget(settings);
        outputWidget.setTtyConnector(output);
        outputWidget.start();
        shellContainer.setBackground(theme.background);
    }

    public OutputTty output() { return output; }
    public JediTermWidget outputWidget() { return outputWidget; }
    public JComponent shellContainer() { return shellContainer; }

    public void print(String msg, Color color) { output.print(msg, color); }
    public void clear() { output.clear(); }

    /** Startet die Shell beim ersten Öffnen (oder nach "exit") neu. */
    public JediTermWidget ensureShell() throws IOException {
        if (shell != null && shell.process.isAlive()) return shellWidget;
        closeShell();
        ShellTty tty = new ShellTty(Pty.shell(directory, 120, 30));
        shell = tty;
        shellWidget = new JediTermWidget(settings);
        shellWidget.setTtyConnector(tty);
        shellWidget.start();
        shellContainer.add(shellWidget, BorderLayout.CENTER);
        shellContainer.revalidate();

        Thread watcher = new Thread(() -> {
            try {
                tty.process.waitFor();
                SwingUtilities.invokeLater(() -> {
                    if (shell == tty) {
                        closeShell();
                        onShellExit.run();
                    }
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "thide-shell-watch");
        watcher.setDaemon(true);
        watcher.start();
        return shellWidget;
    }

    /** @return true, wenn dafür eine bestehende Shell beendet wurde */
    public boolean setDirectory(File folder) {
        boolean changed = folder != null && !folder.equals(directory);
        directory = folder;
        if (!changed || shell == null) return false;
        closeShell();
        return true;
    }

    public boolean wantsKeys(Component focusOwner) {
        if (focusOwner == null) return false;
        if (shellWidget != null && SwingUtilities.isDescendingFrom(focusOwner, shellWidget)) return true;
        return output.isRunning() && SwingUtilities.isDescendingFrom(focusOwner, outputWidget);
    }

    private void closeShell() {
        if (shellWidget == null) return;
        JediTermWidget widget = shellWidget;
        ShellTty old = shell;
        shellWidget = null;
        shell = null;
        widget.close();
        old.close();
        shellContainer.remove(widget);
        shellContainer.repaint();
    }

    public void close() {
        closeShell();
        outputWidget.close();
        output.close();
    }
}
