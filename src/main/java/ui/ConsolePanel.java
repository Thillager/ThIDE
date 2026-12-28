package ui;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.io.IOException;

import com.jediterm.terminal.ui.JediTermWidget;
import config.TIDEProperties;
import config.Theme;
import ui.terminal.OutputTty;
import ui.terminal.TerminalSession;

@SuppressWarnings({"serial", "this-escape"})
public class ConsolePanel extends JPanel {

    private static final String OUTPUT = "output";
    private static final String SHELL = "shell";

    private final CardLayout cards = new CardLayout();
    private final JPanel cardPanel = new JPanel(cards);
    private final TerminalSession session;
    private final JToggleButton outputTab = new JToggleButton("AUSGABE", true);
    private final JToggleButton shellTab = new JToggleButton("TERMINAL");

    // Die beiden Unter-Panels für Ein-/Ausblenden
    private final JPanel contentPanel;
    private final JPanel buttonPanel;
    private boolean collapsed = false;

    public ConsolePanel() {
        super(new BorderLayout());

        Theme t = MainWindow.THEME;

        // ==========================================
        // 1. UNTER-PANEL: INHALT (Konsole, Input, X-Button)
        // ==========================================
        contentPanel = new JPanel(new BorderLayout());
        contentPanel.setOpaque(false);

        // Header mit Reitern und Schließen-Kreuz (✕)
        JPanel tabs = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 2));
        tabs.setOpaque(false);
        ButtonGroup group = new ButtonGroup();
        for (JToggleButton tab : new JToggleButton[]{outputTab, shellTab}) {
            tab.setForeground(t.foreground);
            tab.setFont(tab.getFont().deriveFont(Font.BOLD, 11f));
            tab.setFocusable(false);
            tab.putClientProperty("JButton.buttonType", "toolBarButton");
            group.add(tab);
            tabs.add(tab);
        }
        outputTab.addActionListener(e -> showOutput());
        shellTab.addActionListener(e -> showShell());

        JButton closeBtn = new JButton(new SymbolIcon(SymbolIcon.Type.CLOSE, 12));
        closeBtn.setForeground(t.foreground);
        closeBtn.setOpaque(false);
        closeBtn.setContentAreaFilled(false);
        closeBtn.setBorderPainted(false);
        closeBtn.setFocusPainted(false);
        closeBtn.setFont(closeBtn.getFont().deriveFont(11f));
        closeBtn.setCursor(new Cursor(Cursor.HAND_CURSOR));
        closeBtn.setToolTipText("Konsole ausblenden");

        JPanel header = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setColor(new Color(20, 20, 20, 120));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.dispose();
            }
        };
        header.setOpaque(false);
        header.add(tabs, BorderLayout.CENTER);
        header.add(closeBtn, BorderLayout.EAST);
        contentPanel.add(header, BorderLayout.NORTH);

        // Die beiden Terminals (Ausgabe und Shell)
        session = new TerminalSession(t, this::onShellExit);
        cardPanel.setBackground(t.background);
        cardPanel.add(session.outputWidget(), OUTPUT);
        cardPanel.add(session.shellContainer(), SHELL);
        contentPanel.add(cardPanel, BorderLayout.CENTER);


        // ==========================================
        // 2. UNTER-PANEL: KNOPF (Enthält den Einblend-Button)
        // ==========================================
        buttonPanel = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setColor(new Color(25, 25, 26, 80));
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.dispose();
            }
        };
        buttonPanel.setOpaque(false);

        JButton expandBtn = new JButton(new SymbolIcon(SymbolIcon.Type.EXPAND, 14));
        expandBtn.setForeground(t.foreground);
        expandBtn.setOpaque(false);
        expandBtn.setContentAreaFilled(false);
        expandBtn.setBorderPainted(false);
        expandBtn.setFocusPainted(false);
        expandBtn.setFont(expandBtn.getFont().deriveFont(13f));
        expandBtn.setCursor(new Cursor(Cursor.HAND_CURSOR));
        expandBtn.setToolTipText("Konsole einblenden");
        buttonPanel.add(expandBtn);

        // Beide Unter-Panels zum Hauptpanel hinzufügen
        add(contentPanel, BorderLayout.CENTER);
        add(buttonPanel, BorderLayout.SOUTH);

        // Initialer Zustand: Inhalt sichtbar, Button-Panel weg
        buttonPanel.setVisible(false);
        setPreferredSize(new Dimension(0, TIDEProperties.CONSOLE_HEIGHT));

        // Listener für die Buttons
        closeBtn.addActionListener(e -> setCollapsed(true));
        expandBtn.addActionListener(e -> setCollapsed(false));
    }

    /**
     * Schaltet zwischen eingeklapptem (nur Balken mit ⊞) und ausgeklapptem Zustand um.
     */
    public void setCollapsed(boolean collapse) {
        this.collapsed = collapse;

        contentPanel.setVisible(!collapse);
        buttonPanel.setVisible(collapse);

        if (collapse) {
            setPreferredSize(new Dimension(0, 28)); // Schmaler Streifen für den Button
        } else {
            setPreferredSize(new Dimension(0, TIDEProperties.CONSOLE_HEIGHT)); // Ursprüngliche Höhe
        }

        revalidate();
        repaint();

        // Falls das Panel in einem JSplitPane liegt, aktualisieren wir das Layout
        Container p = getParent();
        if (p instanceof JSplitPane split) {
            // Optional: Divider-Anpassung, falls gewünscht
        }
    }

    public boolean isCollapsed() {
        return collapsed;
    }

    public OutputTty getOutput() { return session.output(); }

    public void log(String msg, Color color) {
        session.print(msg, color);
    }

    /** Ausgabe-Reiter nach vorne holen (beim Starten eines Programms). */
    public void showOutput() {
        outputTab.setSelected(true);
        cards.show(cardPanel, OUTPUT);
        if (collapsed) setCollapsed(false);
        SwingUtilities.invokeLater(() -> session.outputWidget().requestFocusInWindow());
    }

    private void showShell() {
        cards.show(cardPanel, SHELL);
        try {
            JediTermWidget shell = session.ensureShell();
            SwingUtilities.invokeLater(shell::requestFocusInWindow);
        } catch (IOException | RuntimeException e) {
            log("[TERMINAL] Shell konnte nicht gestartet werden: " + e.getMessage() + "\n", Color.RED);
            showOutput();
        }
    }

    private void onShellExit() {
        log("[TERMINAL] Shell beendet. Der Reiter TERMINAL startet eine neue.\n", Color.GRAY);
        showOutput();
    }

    /** Arbeitsverzeichnis der Shell; eine laufende Shell wird dort neu gestartet. */
    public void setWorkingDirectory(File folder) {
        if (session.setDirectory(folder) && shellTab.isSelected()) showShell();
    }

    /** True, wenn Tastenkürzel an das Terminal gehen sollen statt an die IDE. */
    public boolean terminalWantsKeys(Component focusOwner) {
        return session.wantsKeys(focusOwner);
    }

    public void shutdown() {
        session.close();
    }

    public void clear() {
        session.clear();
    }
}