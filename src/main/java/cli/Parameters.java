package cli;

import cli.DebugMode; // ggf. dein Package anpassen

public class Parameters {
	public static boolean debug;
	public static boolean refresh;

	public static void printParameters(String[] args) {
		if (containsParameter(args, "--debug")) {
			DebugMode.log(java.util.Arrays.toString(args));
		}
	}

	public static boolean containsParameter(String[] params, String target) {
		if (params == null || target == null) {
			return false;
		}
		for (String param : params) {
			if (target.equals(param)) {
				return true;
			}
		}
		return false;
	}

	public static boolean handleStartupParameters(String[] args) {
		debug = containsParameter(args, "--debug");
		refresh = containsParameter(args, "--refresh");

		DebugMode.setEnabled(debug);
		DebugMode.log("Debug mode activated");

		if (refresh && IpcBridge.sendToRunningInstance("REFRESH")) {
			return true;
		}
		return false;
	}
}