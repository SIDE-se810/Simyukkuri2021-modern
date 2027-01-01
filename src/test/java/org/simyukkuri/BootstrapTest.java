package org.simyukkuri;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

public class BootstrapTest {

	@Test
	@DisplayName("子JVMコマンド: ヒープ・OOMダンプ・マーカー・対象クラス・引数が並ぶ")
	public void testBuildChildCommandForGame() {
		List<String> cmd = Bootstrap.buildChildCommand("/path/to/java", 4096L, "/path/to/game.jar",
				"org.simyukkuri.SimYukkuri", Collections.<String>emptyList(), new String[] { "a", "b" });
		assertEquals("/path/to/java", cmd.get(0));
		assertTrue(cmd.contains("-Xmx4096m"));
		assertTrue(cmd.contains("-XX:+HeapDumpOnOutOfMemoryError"));
		assertTrue(cmd.contains("-D" + Bootstrap.BOOTSTRAPPED_PROPERTY + "=true"));
		int cpIndex = cmd.indexOf("-cp");
		assertTrue(cpIndex > 0);
		assertEquals("/path/to/game.jar", cmd.get(cpIndex + 1));
		assertEquals("org.simyukkuri.SimYukkuri", cmd.get(cpIndex + 2));
		assertEquals(Arrays.asList("a", "b"), cmd.subList(cmd.size() - 2, cmd.size()));
	}

	@Test
	@DisplayName("ヒープダンプは実行時に有効化でき、VMオプションとして true と読み戻せる")
	public void testEnableHeapDumpOnOutOfMemoryError() {
		assertTrue(Bootstrap.enableHeapDumpOnOutOfMemoryError());
		HotSpotDiagnosticMXBean bean =
				ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
		assertEquals("true", bean.getVMOption("HeapDumpOnOutOfMemoryError").getValue());
	}

	@Test
	@DisplayName("子JVMコマンド: エディタ対象と引き継ぎプロパティが反映される")
	public void testBuildChildCommandForEditor() {
		List<String> cmd = Bootstrap.buildChildCommand("java", 2048L, "classes",
				"org.simyukkuri.editor.SaveEditor",
				Arrays.asList("-Dsimyukkuri.config=/tmp/custom.ini"), new String[0]);
		assertTrue(cmd.contains("-Xmx2048m"));
		assertTrue(cmd.contains("-Dsimyukkuri.config=/tmp/custom.ini"));
		assertEquals("org.simyukkuri.editor.SaveEditor", cmd.get(cmd.size() - 1));
	}
}
