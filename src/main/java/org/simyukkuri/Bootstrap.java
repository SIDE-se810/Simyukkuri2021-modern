package org.simyukkuri;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.simyukkuri.editor.SaveEditor;
import org.simyukkuri.system.PerformanceConfig;

/**
 * jar のエントリポイント (ブートストラップ).
 *
 * <p>ヒープ上限 (-Xmx) は JVM 起動前にしか決められないため、この小さな
 * ランチャが simyukkuri.ini を読み、heap が指定されていれば適切な JVM
 * オプションで本体を子プロセスとして再起動する。再起動した子には
 * {@code simyukkuri.bootstrapped=true} を渡し、ループを防ぐ。
 * heap が未指定・不正な場合は再起動せず、そのまま本体を起動する。
 *
 * <p>使い方: {@code java -jar Simyukkuri.jar [--editor]}。
 * {@code --editor} の場合はセーブデータエディタを起動する (旧 run_editor
 * スクリプトの置き換え)。
 *
 * <p>既知の制限: 子プロセスへ引き継ぐのは simyukkuri.* システムプロパティのみで、
 * 親 JVM のその他のオプション (-javaagent 等) は引き継がない。配布形態である
 * fat jar からの起動ではクラスパスは jar 自身となり過不足は生じないが、
 * IDE 等のクラスディレクトリ配置から heap 指定付きで起動した場合は
 * java.class.path に頼るため、特殊なクラスローダ構成では不足しうる。
 */
public final class Bootstrap {

	/** 再起動済みであることを示すシステムプロパティ */
	public static final String BOOTSTRAPPED_PROPERTY = "simyukkuri.bootstrapped";

	private static final String GAME_MAIN_CLASS = "org.simyukkuri.SimYukkuri";
	private static final String EDITOR_MAIN_CLASS = "org.simyukkuri.editor.SaveEditor";
	private static final String EDITOR_OPTION = "--editor";

	private Bootstrap() {
	}

	/**
	 * エントリポイント.
	 *
	 * @param args 先頭が --editor の場合はエディタを起動する
	 * @throws Exception 本体を同一プロセスで起動した場合の例外
	 */
	public static void main(String[] args) throws Exception {
		installUncaughtExceptionLogger();
		boolean editor = args.length > 0 && EDITOR_OPTION.equals(args[0]);
		String[] appArgs = editor ? tail(args) : args;

		if ("true".equals(System.getProperty(BOOTSTRAPPED_PROPERTY))) {
			runTarget(editor, appArgs);
			return;
		}

		PerformanceConfig config = PerformanceConfig.load();
		long heapMb = config.getHeapMegabytes();
		System.out.println("[Bootstrap] config=" + config.getSourceDescription()
				+ ", threads=" + config.getThreadsRaw()
				+ " (resolved " + config.resolveThreads() + ")"
				+ ", renderer=" + config.getRenderer()
				+ ", heap=" + (heapMb < 0 ? "default" : heapMb + "m"));

		if (heapMb < 0) {
			runTarget(editor, appArgs);
			return;
		}

		List<String> command = buildChildCommand(resolveJavaExecutable(), heapMb, resolveClasspath(),
				editor ? EDITOR_MAIN_CLASS : GAME_MAIN_CLASS, forwardProperties(), appArgs);
		System.out.println("[Bootstrap] relaunching: " + String.join(" ", command));

		ProcessBuilder builder = new ProcessBuilder(command);
		builder.inheritIO();
		final Process child = builder.start();
		Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
			@Override
			public void run() {
				child.destroy();
			}
		}));

		int exitCode;
		try {
			exitCode = child.waitFor();
		} catch (InterruptedException e) {
			child.destroy();
			Thread.currentThread().interrupt();
			exitCode = 130;
		}
		System.exit(exitCode);
	}

	/**
	 * 想定外のスレッド死がスタックトレース付きでログに残るよう、
	 * デフォルトの未捕捉例外ハンドラを設置する (Phase 1.5 から前倒し)。
	 * 本体を直接起動した場合に備え、{@code SimYukkuri.main} からも呼ばれる。
	 */
	static void installUncaughtExceptionLogger() {
		Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
			@Override
			public void uncaughtException(Thread thread, Throwable error) {
				System.err.println("[UncaughtException] thread=" + thread.getName());
				error.printStackTrace();
			}
		});
	}

	private static void runTarget(boolean editor, String[] appArgs) {
		// 同一プロセス経路では起動時フラグが付かないため、実行時に有効化する
		// (子 JVM 経路ではコマンドライン側で既に有効。設定は冪等)
		enableHeapDumpOnOutOfMemoryError();
		if (editor) {
			SaveEditor.main(appArgs);
		} else {
			SimYukkuri.main(appArgs);
		}
	}

	/**
	 * OOM 時のヒープダンプ ({@code HeapDumpOnOutOfMemoryError}) を、この JVM で
	 * 有効化する。子 JVM 再起動経路ではコマンドラインの
	 * {@code -XX:+HeapDumpOnOutOfMemoryError} が効くが、heap 未指定の同一
	 * プロセス経路では起動時フラグが付かず、OOM の証拠が残らない。この
	 * フラグは HotSpot の manageable フラグなので、MXBean 経由で実行時に
	 * 設定できる。有効化できなくても起動は止めず、警告をログに残すだけとする。
	 *
	 * @return 読み戻して有効 (true) が確認できれば true
	 */
	static boolean enableHeapDumpOnOutOfMemoryError() {
		try {
			HotSpotDiagnosticMXBean bean =
					ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
			if (bean == null) {
				System.err.println("[Bootstrap] warning: HotSpotDiagnosticMXBean is"
						+ " unavailable; heap dump on OOM stays disabled");
				return false;
			}
			bean.setVMOption("HeapDumpOnOutOfMemoryError", "true");
			VMOption option = bean.getVMOption("HeapDumpOnOutOfMemoryError");
			if (option == null || !"true".equalsIgnoreCase(option.getValue())) {
				System.err.println("[Bootstrap] warning: HeapDumpOnOutOfMemoryError"
						+ " could not be enabled");
				return false;
			}
			return true;
		} catch (Exception e) {
			System.err.println("[Bootstrap] warning: failed to enable heap dump"
					+ " on OOM: " + e);
			return false;
		}
	}

	private static String[] tail(String[] args) {
		String[] rest = new String[args.length - 1];
		System.arraycopy(args, 1, rest, 0, rest.length);
		return rest;
	}

	/**
	 * 子 JVM のコマンドラインを組み立てる (テスト用に分離)。
	 *
	 * @param javaExecutable java 実行ファイルのパス
	 * @param heapMb ヒープ上限 (MB)
	 * @param classpath 子のクラスパス
	 * @param targetMainClass 起動するメインクラス
	 * @param systemProperties "-Dkey=value" 形式で引き継ぐプロパティ
	 * @param appArgs アプリケーション引数
	 * @return コマンドライン
	 */
	static List<String> buildChildCommand(String javaExecutable, long heapMb, String classpath,
			String targetMainClass, List<String> systemProperties, String[] appArgs) {
		List<String> command = new ArrayList<String>();
		command.add(javaExecutable);
		command.add("-Xmx" + heapMb + "m");
		command.add("-XX:+HeapDumpOnOutOfMemoryError");
		command.addAll(systemProperties);
		command.add("-D" + BOOTSTRAPPED_PROPERTY + "=true");
		command.add("-cp");
		command.add(classpath);
		command.add(targetMainClass);
		for (String arg : appArgs) {
			command.add(arg);
		}
		return command;
	}

	/** simyukkuri.* システムプロパティ (マーカー自身を除く) を子へ引き継ぐ形で列挙する。 */
	private static List<String> forwardProperties() {
		List<String> props = new ArrayList<String>();
		for (Map.Entry<Object, Object> e : System.getProperties().entrySet()) {
			String key = String.valueOf(e.getKey());
			if (key.startsWith("simyukkuri.") && !BOOTSTRAPPED_PROPERTY.equals(key)) {
				props.add("-D" + key + "=" + String.valueOf(e.getValue()));
			}
		}
		return props;
	}

	/** 実行中 JVM の java 実行ファイル (Windows では java.exe を優先する)。 */
	private static String resolveJavaExecutable() {
		String javaHome = System.getProperty("java.home");
		File exe = new File(javaHome, "bin" + File.separator + "java.exe");
		if (exe.isFile()) {
			return exe.getAbsolutePath();
		}
		return new File(javaHome, "bin" + File.separator + "java").getAbsolutePath();
	}

	/**
	 * 子のクラスパス。fat jar から起動した場合はその jar 自身、
	 * それ以外 (IDE・クラスディレクトリ配置) は java.class.path。
	 */
	private static String resolveClasspath() {
		try {
			File codeSource = new File(Bootstrap.class.getProtectionDomain()
					.getCodeSource().getLocation().toURI());
			if (codeSource.isFile()) {
				return codeSource.getAbsolutePath();
			}
		} catch (Exception e) {
			System.out.println("[Bootstrap] classpath detection failed: " + e.getMessage());
		}
		return System.getProperty("java.class.path");
	}
}
