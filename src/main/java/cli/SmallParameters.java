package cli;

import java.io.File;
import javax.swing.SwingUtilities;
import ui.FileTreePanel;

public class SmallParameters {
	private static FileTreePanel fileTreePanel;
	private static File currentProjectFolder;

	public static void setFileTreePanel(FileTreePanel panel) {
		fileTreePanel = panel;
	}

	public static void setCurrentProjectFolder(File folder) {
		currentProjectFolder = folder;
	}

	public static void refreshFileTree() {
		DebugMode.log("[Refresh] folder=" + currentProjectFolder + ", panel=" + fileTreePanel);
		if (currentProjectFolder != null && fileTreePanel != null) {
			SwingUtilities.invokeLater(() -> fileTreePanel.updateFileTree(currentProjectFolder));
		}
	}
}