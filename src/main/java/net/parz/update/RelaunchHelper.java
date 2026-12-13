package net.parz.update;

import javax.swing.JLabel;
import javax.swing.JWindow;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Runs in its own small Java process after the game ended during the start-up update (see StartupUpdate): waits
 * until the old mod jar is no longer locked, puts the new jar in its place and starts the instance again with the
 * launcher. If the swap fails, the old jar is put back. Only uses the Java standard library. This must stay ONE class
 * (no inner or anonymous classes): StartupUpdate copies just this class file to a temp folder.
 *
 * Arguments: old jar, new file (.new), final jar, temp folder of this helper, new version, old version,
 * launcher executable ("-" if unknown), instance id.
 */
public final class RelaunchHelper {
	private RelaunchHelper() {
	}

	public static void main(String[] args) throws Exception {
		Path oldJar = Path.of(args[0]);
		Path newFile = Path.of(args[1]);
		Path finalJar = Path.of(args[2]);
		Path tempDir = Path.of(args[3]);
		String version = args[4];
		String current = args[5];
		String launcher = args[6];
		String instance = args[7];

		JWindow[] window = new JWindow[1];
		try {
			if (!GraphicsEnvironment.isHeadless()) {
				SwingUtilities.invokeAndWait(() -> {
					JLabel label = new JLabel("Parz " + current + "  >  " + version + "  -  updating, the game restarts by itself", SwingConstants.CENTER);
					label.setFont(new Font("Dialog", Font.BOLD, 15));
					label.setForeground(new Color(0xE8E0FF));
					label.setOpaque(true);
					label.setBackground(new Color(0x1A0F33));
					label.setBorder(javax.swing.BorderFactory.createLineBorder(new Color(0x6A4BFF), 2));
					window[0] = new JWindow();
					window[0].add(label);
					window[0].setSize(520, 64);
					window[0].setLocationRelativeTo(null);
					window[0].setAlwaysOnTop(true);
					window[0].setVisible(true);
				});
			}
		} catch (Throwable ignored) {
			// no window, the update works without it
		}

		Path backup = oldJar.resolveSibling(oldJar.getFileName() + ".old");
		boolean swapped = false;
		for (int i = 0; i < 90 && !swapped; i++) {
			Thread.sleep(1000);
			try {
				Files.move(oldJar, backup, StandardCopyOption.REPLACE_EXISTING); // fails while the game still locks it
			} catch (Exception stillLocked) {
				continue;
			}
			try {
				Files.move(newFile, finalJar, StandardCopyOption.REPLACE_EXISTING);
				swapped = true;
				Files.deleteIfExists(backup);
			} catch (Exception e) {
				try {
					Files.move(backup, oldJar, StandardCopyOption.REPLACE_EXISTING); // put the old jar back
				} catch (Exception ignored) {
					// nothing more to do
				}
				break;
			}
		}

		if (!"-".equals(launcher)) {
			Thread.sleep(2500); // let the launcher notice that the first game process ended
			try {
				new ProcessBuilder(launcher, "-l", instance).start();
			} catch (Exception ignored) {
				// the user starts the game by hand
			}
		}
		Thread.sleep(3000);
		if (window[0] != null) {
			window[0].dispose();
		}
		try {
			Path pkg = tempDir.resolve("net").resolve("parz").resolve("update");
			Files.deleteIfExists(pkg.resolve("RelaunchHelper.class"));
			Files.deleteIfExists(pkg);
			Files.deleteIfExists(tempDir.resolve("net").resolve("parz"));
			Files.deleteIfExists(tempDir.resolve("net"));
			Files.deleteIfExists(tempDir);
		} catch (Exception ignored) {
			// the temp folder stays, harmless
		}
		System.exit(0);
	}
}
