package ui;

import ai.AiService;
import ai.OllamaClient;
import config.Theme;
import config.TIDEPreferences;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.concurrent.ExecutionException;

/** Der Teil der Einstellungen, der nur im KI-Modus sichtbar ist. */
class AiSettingsPanel extends JPanel {

	private final JComboBox<Entry> modelBox = new JComboBox<>();
	private final JButton reload = new JButton("Neu laden");
	private final JSpinner count;
	private final JCheckBox autoImport;
	private final JLabel status = new JLabel(" ");
	private boolean loaded;
	private boolean loading;
	private boolean closed;
	private boolean started;

	private record Entry(OllamaClient.Model model) {
		@Override public String toString() { return model.label(); }
	}

	AiSettingsPanel(Theme theme) {
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setOpaque(false);
		setAlignmentX(Component.LEFT_ALIGNMENT);

		modelBox.setPreferredSize(new Dimension(460, 28));
		modelBox.setBackground(theme.backgroundLight);
		modelBox.setForeground(theme.foreground);
		reload.setBackground(theme.backgroundLight);
		reload.setForeground(theme.foreground);
		reload.setFocusPainted(false);
		reload.addActionListener(e -> {
			loaded = false;
			loadModels();
		});
		add(row(label("Modell: ", theme), modelBox, Box.createHorizontalStrut(8), reload));

		count = new JSpinner(new SpinnerNumberModel(
			Math.max(1, Math.min(5, TIDEPreferences.getAiSuggestionCount())), 1, 5, 1));
		add(row(label("Anzahl KI-Vorschläge: ", theme), count));

		autoImport = new JCheckBox("Fehlende Imports beim Übernehmen automatisch ergänzen",
			TIDEPreferences.getAiAutoImport());
		autoImport.setOpaque(false);
		autoImport.setForeground(theme.foregroundDim);
		add(row(autoImport));

		status.setForeground(theme.foregroundDim);
		status.setFont(config.Fonts.ui("Segoe UI", Font.PLAIN, 11));
		add(row(status));
	}

	private static JLabel label(String text, Theme theme) {
		JLabel l = new JLabel(text);
		l.setForeground(theme.foregroundDim);
		l.setFont(config.Fonts.ui("Segoe UI", Font.PLAIN, 13));
		return l;
	}

	private static JPanel row(Component... parts) {
		JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 3));
		row.setOpaque(false);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		for (Component c : parts) row.add(c);
		return row;
	}

	/** Startet Ollama bei Bedarf im Hintergrund und füllt die Modellliste. */
	void loadModels() {
		if (loaded || loading) return;
		loading = true;
		started = true;
		reload.setEnabled(false);
		status.setText("Starte Ollama und prüfe heruntergeladene Modelle …");
		new SwingWorker<List<OllamaClient.Model>, Void>() {
			@Override
			protected List<OllamaClient.Model> doInBackground() throws Exception {
				return AiService.getInstance().loadModels();
			}

			@Override
			protected void done() {
				loading = false;
				reload.setEnabled(true);
				// Dialog inzwischen ohne KI-Modus geschlossen
				if (closed) {
					AiService.getInstance().shutdownAsync();
					return;
				}
				try {
					show(get());
					loaded = true;
				} catch (ExecutionException e) {
					status.setText(e.getCause().getMessage());
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		}.execute();
	}

	private void show(List<OllamaClient.Model> models) {
		modelBox.removeAllItems();
		for (OllamaClient.Model m : models) {
			Entry entry = new Entry(m);
			modelBox.addItem(entry);
			if (m.name().equals(TIDEPreferences.getAiModel())) modelBox.setSelectedItem(entry);
		}
		status.setText(models.isEmpty()
			? "Kein geeignetes Modell heruntergeladen. Beispiel: ollama pull qwen2.5-coder:1.5b"
			: models.size() + " geeignete(s) Modell(e) gefunden. Vorschläge erscheinen beim Tippen oder mit Strg+Leertaste.");
	}

	void save() {
		// Solange keine Liste da ist, bleibt das bisher gewählte Modell erhalten.
		if (modelBox.getSelectedItem() instanceof Entry entry) TIDEPreferences.saveAiModel(entry.model().name());
		TIDEPreferences.saveAiSuggestionCount((int) count.getValue());
		TIDEPreferences.saveAiAutoImport(autoImport.isSelected());
	}

	/** Dialog wurde geschlossen, ohne dass der KI-Modus aktiv ist. */
	void close() {
		closed = true;
		if (started && !loading) AiService.getInstance().shutdownAsync();
	}
}
