package ui.terminal;

import com.jediterm.terminal.model.StyleState;
import com.jediterm.terminal.model.TerminalTextBuffer;
import com.jediterm.terminal.ui.JediTermWidget;
import com.jediterm.terminal.ui.TerminalPanel;
import com.jediterm.terminal.ui.settings.SettingsProvider;
import config.Fonts;

/** JediTerm-Widget, das seine Schrift zur Laufzeit neu laden kann. */
class TerminalWidget extends JediTermWidget implements Fonts.SelfStyled {

    TerminalWidget(SettingsProvider settings) { super(settings); }

    @Override
    protected TerminalPanel createTerminalPanel(SettingsProvider settings, StyleState style,
                                                TerminalTextBuffer buffer) {
        return new Panel(settings, buffer, style);
    }

    @Override
    public void reloadFont() { ((Panel) getTerminalPanel()).reloadFont(); }

    private static final class Panel extends TerminalPanel {
        Panel(SettingsProvider settings, TerminalTextBuffer buffer, StyleState style) {
            super(settings, buffer, style);
        }
        void reloadFont() { reinitFontAndResize(); }
    }
}
