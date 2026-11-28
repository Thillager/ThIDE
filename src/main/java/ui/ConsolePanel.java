package ui;

import javax.swing.*;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;

import config.TIDEProperties;
import config.Theme;

@SuppressWarnings({"serial", "this-escape"})
public class ConsolePanel extends JPanel {

    private JTextPane consolePane;
    private JTextField terminalInput;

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

        // Header mit Titel und Schließen-Kreuz (✕)
        JLabel titleLabel = new JLabel("  CONSOLE");
        titleLabel.setForeground(t.foreground);
        titleLabel.setFont(titleLabel.getFont().deriveFont(Font.BOLD, 11f));
        titleLabel.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));

        JButton closeBtn = new JButton("✕");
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
        header.add(titleLabel, BorderLayout.CENTER);
        header.add(closeBtn, BorderLayout.EAST);
        contentPanel.add(header, BorderLayout.NORTH);

        // Console Pane & Scroll
        consolePane = new JTextPane();
        consolePane.setBackground(t.background);
        consolePane.setForeground(t.foreground);
        consolePane.setFont(new Font("Consolas", Font.PLAIN, 14));
        consolePane.setEditable(false);

        ((javax.swing.text.DefaultCaret) consolePane.getCaret())
            .setUpdatePolicy(javax.swing.text.DefaultCaret.NEVER_UPDATE);

        JScrollPane consoleScroll = new JScrollPane(consolePane);
        consoleScroll.setBorder(null);
        consoleScroll.setBackground(t.background);
        consoleScroll.getViewport().setBackground(t.background);
        contentPanel.add(consoleScroll, BorderLayout.CENTER);

        // Terminal Input
        terminalInput = new JTextField();
        terminalInput.setBackground(t.backgroundLight);
        terminalInput.setForeground(t.foreground);
        terminalInput.setCaretColor(t.accentGreen);
        terminalInput.setFont(new Font("Consolas", Font.PLAIN, 14));
        terminalInput.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, t.border),
            BorderFactory.createEmptyBorder(8, 10, 8, 10)));
        contentPanel.add(terminalInput, BorderLayout.SOUTH);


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

        JButton expandBtn = new JButton("⊞");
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

    public JTextPane getConsolePane() { return consolePane; }
    public JTextField getTerminalInput() { return terminalInput; }

    public void log(String msg, Color color) {
        SwingUtilities.invokeLater(() -> {
            StyledDocument doc = consolePane.getStyledDocument();
            if (doc.getLength() > TIDEProperties.CONSOLE_MAX_CHARS) {
                try {
                    doc.remove(0, TIDEProperties.CONSOLE_TRIM_CHARS);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            Style style = consolePane.addStyle("style", null);
            StyleConstants.setForeground(style, color);
            try {
                doc.insertString(doc.getLength(), msg, style);
                if (config.TIDEPreferences.getConsoleAutoScroll()) {
                    consolePane.setCaretPosition(doc.getLength());
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    public void clear() {
        consolePane.setText("");
    }
}