package lsp;

import org.fife.ui.autocomplete.AutoCompletion;
import org.fife.ui.autocomplete.Completion;
import org.fife.ui.autocomplete.CompletionProvider;

/** AutoCompletion, die nach dem Einfügen auch die fehlenden Imports ergänzt. */
public class LspAutoCompletion extends AutoCompletion {

	public LspAutoCompletion(CompletionProvider provider) {
		super(provider);
	}

	@Override
	protected void insertCompletion(Completion c, boolean typedParamListStartChar) {
		super.insertCompletion(c, typedParamListStartChar);
		if (c instanceof LspCompletion lsp) lsp.applyAdditionalEdits();
	}
}