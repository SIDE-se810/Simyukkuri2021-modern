package org.simyukkuri.system;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 起動設定ファイル (simyukkuri.ini) の [performance] セクションを読む.
 *
 * <p>Phase 0 では器だけを用意し、threads / renderer は読み捨て、heap のみが
 * {@link org.simyukkuri.Bootstrap} 経由で JVM オプションへ反映される。
 * スキーマの正典は docs/performance-config.md。
 *
 * <p>探索順: システムプロパティ {@code simyukkuri.config} で指定されたパス、
 * カレントディレクトリの simyukkuri.ini、jar (またはクラス配置ディレクトリ)
 * と同じディレクトリの simyukkuri.ini。どれも無ければデフォルト値のみで動作する。
 */
public final class PerformanceConfig {

	/** 設定ファイル名 */
	public static final String FILE_NAME = "simyukkuri.ini";
	/** 設定ファイルのパスを上書きするシステムプロパティ */
	public static final String CONFIG_PATH_PROPERTY = "simyukkuri.config";

	/** threads のデフォルト (自動) */
	public static final String DEFAULT_THREADS = "auto";
	/** renderer のデフォルト */
	public static final String DEFAULT_RENDERER = "java2d";
	/** renderpath のデフォルト (従来経路) */
	public static final String DEFAULT_RENDER_PATH = "legacy";
	/** heap 未指定を表す値 */
	public static final long HEAP_UNSPECIFIED = -1L;

	private static final long MIN_HEAP_MB = 128L;
	private static final long MAX_HEAP_MB = 1024L * 1024L;

	private final Map<String, String> performanceValues;
	private final String sourceDescription;

	private PerformanceConfig(Map<String, String> performanceValues, String sourceDescription) {
		this.performanceValues = performanceValues;
		this.sourceDescription = sourceDescription;
	}

	/**
	 * 探索順に従って設定ファイルを読み込む。ファイルが無い場合はデフォルトのみ。
	 *
	 * @return 読み込んだ設定 (値が無い場合は空の設定)
	 */
	public static PerformanceConfig load() {
		File file = findConfigFile();
		if (file == null) {
			return new PerformanceConfig(Collections.<String, String>emptyMap(), "(no config file)");
		}
		return loadFrom(file);
	}

	/**
	 * 指定したファイルから設定を読み込む。読み込み失敗時はデフォルトのみで続行する。
	 *
	 * @param file 設定ファイル
	 * @return 読み込んだ設定
	 */
	static PerformanceConfig loadFrom(File file) {
		Map<String, String> values = new HashMap<String, String>();
		String source = file.getAbsolutePath();
		try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
			String section = "";
			String line;
			while ((line = reader.readLine()) != null) {
				line = line.trim();
				if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
					continue;
				}
				if (line.startsWith("[") && line.endsWith("]")) {
					section = line.substring(1, line.length() - 1).trim().toLowerCase(Locale.ROOT);
					continue;
				}
				int eq = line.indexOf('=');
				if (eq < 0) {
					continue;
				}
				if ("performance".equals(section)) {
					String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
					String value = line.substring(eq + 1).trim();
					values.put(key, value);
				}
			}
		} catch (IOException e) {
			System.out.println("[PerformanceConfig] failed to read " + source + ": " + e.getMessage());
			return new PerformanceConfig(Collections.<String, String>emptyMap(),
					source + " (read failed, defaults used)");
		}
		return new PerformanceConfig(values, source);
	}

	private static File findConfigFile() {
		String override = System.getProperty(CONFIG_PATH_PROPERTY);
		if (override != null && !override.isEmpty()) {
			File f = new File(override);
			if (f.isFile()) {
				return f;
			}
			System.out.println("[PerformanceConfig] config not found: " + override
					+ " (falling back to the default search)");
		}
		File inCurrentDir = new File(FILE_NAME);
		if (inCurrentDir.isFile()) {
			return inCurrentDir;
		}
		try {
			File codeSource = new File(PerformanceConfig.class.getProtectionDomain()
					.getCodeSource().getLocation().toURI());
			File dir = codeSource.isFile() ? codeSource.getParentFile() : codeSource;
			if (dir != null) {
				File besideJar = new File(dir, FILE_NAME);
				if (besideJar.isFile()) {
					return besideJar;
				}
			}
		} catch (Exception e) {
			// 探索の失敗は致命的ではない (デフォルトで続行する)
			System.out.println("[PerformanceConfig] config search failed: " + e.getMessage());
		}
		return null;
	}

	/**
	 * 設定の出所 (デバッグ用表示)。
	 *
	 * @return ファイルパス、または未検出を示す文字列
	 */
	public String getSourceDescription() {
		return sourceDescription;
	}

	/**
	 * threads の生文字列 (未設定時は "auto")。
	 *
	 * @return config に書かれた threads 値
	 */
	public String getThreadsRaw() {
		String v = performanceValues.get("threads");
		return v == null || v.isEmpty() ? DEFAULT_THREADS : v;
	}

	/**
	 * threads を実効スレッド数へ解決する。
	 *
	 * <p>auto は論理プロセッサ数 - 1 (描画・OS 用に 1 つ残す)、最小 1。
	 * 数値指定は 1..論理プロセッサ数の範囲内ならそのまま、範囲外は auto へ丸める。
	 * 解釈できない文字列も auto へ丸める。
	 *
	 * @return 実効スレッド数 (1 以上)
	 */
	public int resolveThreads() {
		int processors = Runtime.getRuntime().availableProcessors();
		int auto = Math.max(1, processors - 1);
		String raw = getThreadsRaw().trim();
		if (raw.equalsIgnoreCase("auto")) {
			return auto;
		}
		try {
			int n = Integer.parseInt(raw);
			if (n >= 1 && n <= processors) {
				return n;
			}
			return auto;
		} catch (NumberFormatException e) {
			return auto;
		}
	}

	/**
	 * renderer の値 (未設定・不正時は "java2d")。
	 *
	 * @return "java2d" または "gpu"
	 */
	public String getRenderer() {
		String v = performanceValues.get("renderer");
		if (v != null && v.trim().equalsIgnoreCase("gpu")) {
			return "gpu";
		}
		return DEFAULT_RENDERER;
	}

	/**
	 * renderpath の値 (Phase 2 ロック分離の描画経路)。
	 *
	 * <p>{@code snapshot} の場合のみスナップショット経路 (ゲームスレッドが
	 * 解決済み描画リスト DTO を構築・公開し、EDT がロックなしで blit する)。
	 * それ以外 (未設定・
	 * {@code legacy}・解釈不能な値) はすべて従来経路 {@code legacy} に丸める。
	 * デフォルトは {@code legacy} で、U1 の間は snapshot を指定しても
	 * 実際の描画は従来経路のまま (DTO の消費は U3)。
	 *
	 * @return "snapshot" または "legacy"
	 */
	public String getRenderPath() {
		String v = performanceValues.get("renderpath");
		if (v != null && v.trim().equalsIgnoreCase("snapshot")) {
			return "snapshot";
		}
		return DEFAULT_RENDER_PATH;
	}

	/**
	 * renderpath が snapshot かどうか。
	 *
	 * @return snapshot なら true
	 */
	public boolean isSnapshotRenderPath() {
		return "snapshot".equals(getRenderPath());
	}

	/**
	 * metrics の値。Phase 1 の計測ロギング
	 * ({@link PerformanceMetrics}) を有効にするかどうか。
	 *
	 * <p>{@code on} の場合のみ有効。それ以外 (未設定・{@code off}・解釈不能な値)
	 * はすべて無効に丸める。デフォルトは無効で、通常プレイには影響しない。
	 *
	 * @return 計測が有効なら true
	 */
	public boolean isMetricsEnabled() {
		String v = performanceValues.get("metrics");
		return v != null && v.trim().equalsIgnoreCase("on");
	}

	/**
	 * heap の値を MB 単位で返す。
	 *
	 * <p>書式: 数値のみ (MB)、または m / g サフィックス付き ("4096m", "4g")。
	 * 大文字小文字は区別しない。有効範囲は 128MB..1TB。
	 *
	 * @return ヒープ上限 (MB)。未設定または不正な場合は {@link #HEAP_UNSPECIFIED}
	 */
	public long getHeapMegabytes() {
		String v = performanceValues.get("heap");
		if (v == null) {
			return HEAP_UNSPECIFIED;
		}
		String s = v.trim().toLowerCase(Locale.ROOT);
		if (s.isEmpty()) {
			return HEAP_UNSPECIFIED;
		}
		long multiplier = 1L;
		if (s.endsWith("g")) {
			multiplier = 1024L;
			s = s.substring(0, s.length() - 1);
		} else if (s.endsWith("m")) {
			s = s.substring(0, s.length() - 1);
		}
		try {
			long base = Long.parseLong(s.trim());
			if (base < 0) {
				return HEAP_UNSPECIFIED;
			}
			// 乗算がオーバーフローして範囲内に見える値を弾くため、例外で検出する
			long mb = Math.multiplyExact(base, multiplier);
			if (mb < MIN_HEAP_MB || mb > MAX_HEAP_MB) {
				return HEAP_UNSPECIFIED;
			}
			return mb;
		} catch (NumberFormatException | ArithmeticException e) {
			return HEAP_UNSPECIFIED;
		}
	}
}
