package org.simyukkuri.system;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class PerformanceConfigTest {

	@TempDir
	File tempDir;

	private PerformanceConfig loadFromText(String text) throws Exception {
		File ini = new File(tempDir, "simyukkuri.ini");
		Files.write(ini.toPath(), text.getBytes(StandardCharsets.UTF_8));
		return PerformanceConfig.loadFrom(ini);
	}

	@Test
	@DisplayName("heap: m/g サフィックスと MB 数値を解釈する")
	public void testHeapParsing() throws Exception {
		assertEquals(4096L, loadFromText("[performance]\nheap = 4096m\n").getHeapMegabytes());
		assertEquals(4096L, loadFromText("[performance]\nheap = 4g\n").getHeapMegabytes());
		assertEquals(2048L, loadFromText("[performance]\nheap = 2048\n").getHeapMegabytes());
		assertEquals(4096L, loadFromText("[performance]\nheap = 4096M\n").getHeapMegabytes());
		assertEquals(8192L, loadFromText("[performance]\nheap = 8G\n").getHeapMegabytes());
	}

	@Test
	@DisplayName("heap: 未指定・不正値・範囲外は HEAP_UNSPECIFIED")
	public void testHeapInvalid() throws Exception {
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED,
				loadFromText("[performance]\n").getHeapMegabytes());
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED,
				loadFromText("[performance]\nheap = abc\n").getHeapMegabytes());
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED,
				loadFromText("[performance]\nheap = 64m\n").getHeapMegabytes());
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED,
				loadFromText("[performance]\nheap = 0\n").getHeapMegabytes());
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED,
				loadFromText("[performance]\nheap = -4096m\n").getHeapMegabytes());
		// g サフィックスの乗算オーバーフローで範囲内に化ける値を受理しない
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED,
				loadFromText("[performance]\nheap = 18014398509482112g\n").getHeapMegabytes());
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED,
				loadFromText("[performance]\nheap = 99999999999999999999g\n").getHeapMegabytes());
	}

	@Test
	@DisplayName("存在しない simyukkuri.config 上書き指定はデフォルト探索へフォールバックする")
	public void testMissingOverrideFallsBackToDefaultSearch() throws Exception {
		// デフォルト探索 (カレントディレクトリ → コード配置ディレクトリ隣) で
		// 見つかるはずの ini を事前に特定する。カレントディレクトリに無い環境では
		// コード配置ディレクトリ隣に用意し、CWD に依存しない形で検証する
		File inCurrentDir = new File(PerformanceConfig.FILE_NAME);
		File besideCodeSource = null;
		boolean createdBesideCodeSource = false;
		File expected;
		if (inCurrentDir.isFile()) {
			expected = inCurrentDir;
		} else {
			File codeSource = new File(PerformanceConfig.class.getProtectionDomain()
					.getCodeSource().getLocation().toURI());
			File dir = codeSource.isFile() ? codeSource.getParentFile() : codeSource;
			besideCodeSource = new File(dir, PerformanceConfig.FILE_NAME);
			if (!besideCodeSource.isFile()) {
				Files.write(besideCodeSource.toPath(),
						"[performance]\nrenderer = gpu\n".getBytes(StandardCharsets.UTF_8));
				createdBesideCodeSource = true;
			}
			expected = besideCodeSource;
		}
		String previous = System.getProperty(PerformanceConfig.CONFIG_PATH_PROPERTY);
		System.setProperty(PerformanceConfig.CONFIG_PATH_PROPERTY,
				new File(tempDir, "does-not-exist.ini").getAbsolutePath());
		try {
			PerformanceConfig config = PerformanceConfig.load();
			assertEquals(expected.getAbsolutePath(), config.getSourceDescription());
		} finally {
			if (previous == null) {
				System.clearProperty(PerformanceConfig.CONFIG_PATH_PROPERTY);
			} else {
				System.setProperty(PerformanceConfig.CONFIG_PATH_PROPERTY, previous);
			}
			if (createdBesideCodeSource) {
				Files.deleteIfExists(besideCodeSource.toPath());
			}
		}
	}

	@Test
	@DisplayName("threads: auto・範囲内数値はそのまま、範囲外・不正値は auto へ丸める")
	public void testThreadsResolution() throws Exception {
		int processors = Runtime.getRuntime().availableProcessors();
		int auto = Math.max(1, processors - 1);
		assertEquals(auto, loadFromText("[performance]\nthreads = auto\n").resolveThreads());
		assertEquals(auto, loadFromText("[performance]\n").resolveThreads());
		assertEquals(1, loadFromText("[performance]\nthreads = 1\n").resolveThreads());
		assertEquals(processors,
				loadFromText("[performance]\nthreads = " + processors + "\n").resolveThreads());
		assertEquals(auto,
				loadFromText("[performance]\nthreads = " + (processors + 100) + "\n").resolveThreads());
		assertEquals(auto, loadFromText("[performance]\nthreads = xyz\n").resolveThreads());
		assertEquals(auto, loadFromText("[performance]\nthreads = 0\n").resolveThreads());
	}

	@Test
	@DisplayName("renderer: gpu 以外は java2d へ丸める")
	public void testRenderer() throws Exception {
		assertEquals("gpu", loadFromText("[performance]\nrenderer = gpu\n").getRenderer());
		assertEquals("gpu", loadFromText("[performance]\nrenderer = GPU\n").getRenderer());
		assertEquals("java2d", loadFromText("[performance]\nrenderer = opengl\n").getRenderer());
		assertEquals("java2d", loadFromText("[performance]\n").getRenderer());
	}

	@Test
	@DisplayName("renderpath: snapshot のみ snapshot、それ以外は legacy に丸める")
	public void testRenderPath() throws Exception {
		assertEquals("snapshot", loadFromText("[performance]\nrenderpath = snapshot\n").getRenderPath());
		assertTrue(loadFromText("[performance]\nrenderpath = SNAPSHOT\n").isSnapshotRenderPath());
		assertEquals("legacy", loadFromText("[performance]\nrenderpath = legacy\n").getRenderPath());
		assertFalse(loadFromText("[performance]\nrenderpath = legacy\n").isSnapshotRenderPath());
		assertEquals("legacy", loadFromText("[performance]\nrenderpath = bogus\n").getRenderPath());
		assertEquals("legacy", loadFromText("[performance]\n").getRenderPath());
	}

	@Test
	@DisplayName("metrics: on のみ有効、それ以外 (未設定・off・不正値) は無効")
	public void testMetrics() throws Exception {
		assertTrue(loadFromText("[performance]\nmetrics = on\n").isMetricsEnabled());
		assertTrue(loadFromText("[performance]\nmetrics = ON\n").isMetricsEnabled());
		assertFalse(loadFromText("[performance]\nmetrics = off\n").isMetricsEnabled());
		assertFalse(loadFromText("[performance]\nmetrics = yes\n").isMetricsEnabled());
		assertFalse(loadFromText("[performance]\n").isMetricsEnabled());
	}

	@Test
	@DisplayName("[performance] 以外のセクションと未知キーは読み捨てる")
	public void testIgnoresOtherSectionsAndKeys() throws Exception {
		PerformanceConfig config = loadFromText(
				"[other]\nheap = 4096m\nthreads = 1\n"
						+ "[performance]\nunknown_key = something\nrenderer = gpu\n");
		assertEquals(PerformanceConfig.HEAP_UNSPECIFIED, config.getHeapMegabytes());
		assertEquals("gpu", config.getRenderer());
		assertEquals(Math.max(1, Runtime.getRuntime().availableProcessors() - 1),
				config.resolveThreads());
	}
}
