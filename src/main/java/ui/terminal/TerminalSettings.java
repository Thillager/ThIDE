package ui.terminal;

import com.jediterm.terminal.TerminalColor;
import com.jediterm.terminal.TextStyle;
import com.jediterm.terminal.ui.settings.DefaultSettingsProvider;
import config.Theme;

import java.awt.Color;
import java.awt.Font;

/** Passt JediTerm an das IDE-Theme an. */
class TerminalSettings extends DefaultSettingsProvider {

    private final Theme theme;

    TerminalSettings(Theme theme) { this.theme = theme; }

    private static TerminalColor convert(Color c) {
        return TerminalColor.rgb(c.getRed(), c.getGreen(), c.getBlue());
    }

    @Override public TerminalColor getDefaultForeground() { return convert(theme.foreground); }
    @Override public TerminalColor getDefaultBackground() { return convert(theme.background); }
    // JediTerm beginnt sonst mit Schwarz auf Weiß, bis die erste Farbe zurückgesetzt wird
    @SuppressWarnings("deprecation")
    @Override public TextStyle getDefaultStyle() { return new TextStyle(getDefaultForeground(), getDefaultBackground()); }

    @Override public float getTerminalFontSize() { return 14f; }

    @Override public Font getTerminalFont() {
        Font consolas = new Font("Consolas", Font.PLAIN, 14);
        return consolas.getFamily().equalsIgnoreCase("Consolas") ? consolas : new Font(Font.MONOSPACED, Font.PLAIN, 14);
    }

    @Override public int getBufferMaxLinesCount() { return 5000; }
    @Override public boolean audibleBell() { return false; }
}
