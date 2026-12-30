package editor;

import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextAreaEditorKit;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.text.DefaultEditorKit;
import java.awt.event.ActionEvent;

/**
 * Editor, dessen automatische Einrückung (Enter, "}") nur Tabs erzeugt, auch
 * wenn die vorherige Zeile mit Leerzeichen eingerückt ist. Selbst getippter
 * und eingefügter Text bleibt unverändert.
 */
public class TabTextArea extends RSyntaxTextArea {

	private boolean autoIndenting;

	public TabTextArea(int rows, int cols) {
		super(rows, cols);
		setTabsEmulated(false);
		wrap(DefaultEditorKit.insertBreakAction);
		wrap(RSyntaxTextAreaEditorKit.rstaCloseCurlyBraceAction);
	}

	private void wrap(String actionName) {
		Action original = getActionMap().get(actionName);
		if (original == null) return;
		getActionMap().put(actionName, new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				autoIndenting = true;
				try {
					original.actionPerformed(e);
				} finally {
					autoIndenting = false;
				}
			}
		});
	}

	private String indent(String text) {
		if (!autoIndenting || text == null) return text;
		int tabSize = getTabSize();
		return Indent.toTabs(text, Indent.unit(getText(), 4, tabSize));
	}

	@Override
	public void replaceSelection(String text) {
		super.replaceSelection(indent(text));
	}

	@Override
	public void insert(String text, int position) {
		super.insert(indent(text), position);
	}

	@Override
	public void replaceRange(String text, int start, int end) {
		super.replaceRange(indent(text), start, end);
	}
}