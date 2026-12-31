package org.simyukkuri.system;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
