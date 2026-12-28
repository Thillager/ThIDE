package config;

import com.formdev.flatlaf.util.FontUtils;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rtextarea.RTextScrollPane;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import java.awt.*;
import java.awt.font.FontRenderContext;

/** Zentrale Stelle für die in den Einstellungen gewählte Schriftart. */
public final class Fonts {

	/** Komponenten, die ihre Schrift selbst neu laden (z.B. das Terminal). */
	public interface SelfStyled {
		void reloadFont();
	}

	private Fonts() {}

	/** Schrift für Editor und Zeilennummern. */
	public static Font editor() {
		return FontUtils.getCompositeFont(TIDEPreferences.getEditorFontFamily(),
			Font.PLAIN, TIDEPreferences.getEditorFontSize());
	}

	/** Schrift für die Oberfläche; fallback gilt, solange nichts gewählt wurde. */
	public static Font ui(String fallback, int style, int size) {
		String family = TIDEPreferences.hasEditorFontFamily()
			? TIDEPreferences.getEditorFontFamily() : fallback;
		return FontUtils.getCompositeFont(family, style, size);
	}

	/** Terminal: gewählte Schrift nur, wenn sie dicktengleich ist (sonst verrutschen die Spalten). */
	public static Font terminal(int size) {
		Font chosen = ui("Consolas", Font.PLAIN, size);
		FontRenderContext frc = new FontRenderContext(null, true, true);
		boolean monospaced = chosen.getStringBounds("iiii", frc).getWidth()
			== chosen.getStringBounds("WWWW", frc).getWidth();
		if (monospaced && !chosen.getFamily().equals(Font.DIALOG)) return chosen;
		return new Font(Font.MONOSPACED, Font.PLAIN, size);
	}

	/** Setzt die Standardschrift des Look&Feels (für alle neu erzeugten Komponenten). */
	public static void installDefault() {
		if (!TIDEPreferences.hasEditorFontFamily()) return;
		Font base = UIManager.getFont("defaultFont");
		if (base == null) return;
		UIManager.put("defaultFont", new FontUIResource(
				ui(base.getFamily(), base.getStyle(), base.getSize())));
	}

	/** Wendet Schriftart und -größe sofort auf alle offenen Fenster an. */
	public static void applyToOpenWindows() {
		installDefault();
		for (Window window : Window.getWindows()) {
			apply(window);
			// Erst neu anordnen, dann alles neu zeichnen - sonst bleiben Reste des alten Layouts stehen
			window.invalidate();
			window.validate();
			if (window instanceof RootPaneContainer root) root.getRootPane().repaint();
			window.repaint();
		}
	}

	private static void apply(Component c) {
		if (c instanceof SelfStyled s) {
			s.reloadFont();
			return;
		}
		if (c instanceof RTextScrollPane sp && sp.getTextArea() instanceof RSyntaxTextArea textArea) {
			applyToEditor(sp, textArea);
			return;
		}
		Font old = c.getFont();
		if (old != null) c.setFont(ui(old.getFamily(), old.getStyle(), old.getSize()));
		if (c instanceof JMenu menu) apply(menu.getPopupMenu());
		if (c instanceof Container container) {
			for (Component child : container.getComponents()) apply(child);
		}
	}

	public static void applyToEditor(RTextScrollPane sp, RSyntaxTextArea textArea) {
		Font font = editor();
		textArea.setFont(font);
		sp.getGutter().setLineNumberFont(font);
		sp.getVerticalScrollBar().setUnitIncrement(textArea.getFontMetrics(font).getHeight());
	}
}