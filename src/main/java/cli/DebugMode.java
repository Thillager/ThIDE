package cli; // ggf. dein Package anpassen

public class DebugMode {
	private static boolean enabled = false;

	public static void setEnabled(boolean value) {
		enabled = value;
	}

	public static boolean isEnabled() {
		return enabled;
	}

	public static void log(String message) {
		if (enabled) {
			System.out.println(message);
		}
	}

	public static void err(String message) {
		if (enabled) {
			System.err.println(message);
		}
	}
}