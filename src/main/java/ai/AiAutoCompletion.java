package ai;

import org.fife.ui.autocomplete.AutoCompletion;
import org.fife.ui.autocomplete.AutoCompletionEvent;
import org.fife.ui.autocomplete.Completion;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;

import javax.swing.JList;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

/** AutoCompletion für den KI-Modus: baut nachgelieferte Vorschläge ein und ergänzt Imports. */
public class AiAutoCompletion extends AutoCompletion {

	private final AiCompletionProvider provider;
	private final RSyntaxTextArea textArea;
	private final ImportResolver imports;
	private final BooleanSupplier importsEnabled;
	private boolean refreshing;
	/** Von uns statt der Statuszeile markierter Eintrag (keine Wahl des Nutzers). */
	private String autoSelected;

	public AiAutoCompletion(AiCompletionProvider provider, RSyntaxTextArea textArea, File file,
		BooleanSupplier importsEnabled) {
		super(provider);
		this.provider       = provider;
		this.textArea       = textArea;
		this.imports        = ImportResolver.forFile(file);
		this.importsEnabled = importsEnabled;
		provider.setOnSuggestion(this::showSuggestions);
		// Schließt der Nutzer das Fenster, soll das Modell nicht weiterrechnen.
		addAutoCompletionListener(e -> {
			if (!refreshing && !provider.justRequested()
				&& e.getEventType() == AutoCompletionEvent.Type.POPUP_HIDDEN) provider.cancel();
		});
	}

	/** Steht oben nur die Statuszeile, soll Enter das erste Wort treffen. */
	@Override
	protected int refreshPopupWindow() {
		int line = super.refreshPopupWindow();
		autoSelected = null;
		if (isPopupVisible()) {
			try {
				JList<?> list = popupList();
				if (list != null && list.getModel().getSize() > 1
					&& list.getModel().getElementAt(0) instanceof AiStatus) {
					list.setSelectedIndex(1);
					autoSelected = String.valueOf(list.getSelectedValue());
				}
			} catch (ReflectiveOperationException | RuntimeException e) {
				// siehe unten
			}
		}
		return line;
	}

	private void showSuggestions() {
		if (!textArea.isFocusOwner()) return;
		Object selected = selectedBelowTop();
		refreshing = true;
		try {
			// Am Zeilenanfang oder nach "(" ist noch nichts getippt; trotzdem anzeigen.
			setHideOnNoText(false);
			refreshPopupWindow();
		} finally {
			setHideOnNoText(true);
			refreshing = false;
		}
		if (selected != null) select(selected.toString());
	}

	// ── Auswahl beim Aktualisieren behalten ──────────────────────────────
	// Die Bibliothek bietet dafür keine Schnittstelle. Schlägt der Zugriff
	// fehl, springt die Markierung lediglich wieder nach oben.

	private JList<?> popupList() throws ReflectiveOperationException {
		Field window = AutoCompletion.class.getDeclaredField("popupWindow");
		window.setAccessible(true);
		Object popup = window.get(this);
		if (popup == null) return null;
		Field list = popup.getClass().getDeclaredField("list");
		list.setAccessible(true);
		return (JList<?>) list.get(popup);
	}

	/** Der markierte Eintrag, falls der Nutzer vom obersten weg navigiert ist. */
	private Object selectedBelowTop() {
		if (!isPopupVisible()) return null;
		try {
			JList<?> list = popupList();
			return list != null && list.getSelectedIndex() > 0
				&& !String.valueOf(list.getSelectedValue()).equals(autoSelected) ? list.getSelectedValue() : null;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	private void select(String label) {
		try {
			JList<?> list = popupList();
			if (list == null) return;
			for (int i = 0; i < list.getModel().getSize(); i++) {
				if (label.equals(String.valueOf(list.getModel().getElementAt(i)))) {
					list.setSelectedIndex(i);
					list.ensureIndexIsVisible(i);
					return;
				}
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			// siehe oben
		}
	}

	@Override
	protected void insertCompletion(Completion c, boolean typedParamListStartChar) {
		// Vorschlag und Import zusammen rückgängig machbar
		textArea.beginAtomicEdit();
		try {
			String code = c.getReplacementText();
			super.insertCompletion(c, typedParamListStartChar);
			if (importsEnabled.getAsBoolean() && !(c instanceof AiStatus)) imports.apply(textArea, code);
		} finally {
			textArea.endAtomicEdit();
		}
		provider.cancel();
	}

	@Override
	public void uninstall() {
		provider.cancel();
		super.uninstall();
	}
}
