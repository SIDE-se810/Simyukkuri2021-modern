package org.simyukkuri.entity.core.living.yukkuri;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.simyukkuri.util.WorldTestHelper;

class YukkuriPlayerRelationDelegateTest {
	@BeforeEach
	void setUp() {
		// 被テストコードが GameWorld.get() を参照するため、ワールドを自分で初期化する
		WorldTestHelper.resetWorld();
		WorldTestHelper.initializeMinimalWorld();
	}

	@Test
	void doSurisuriByPlayerReturnsFalseWhenNotFlagged() {
		StubBody body = new StubBody();

		assertFalse(new YukkuriPlayerRelationDelegate(body).doSurisuriByPlayer());
	}

	@Test
	void doSurisuriByPlayerInitialResponseUpdatesTime() {
		StubBody body = new StubBody();
		body.setSurisuriFromPlayer(true);

		assertTrue(new YukkuriPlayerRelationDelegate(body).doSurisuriByPlayer());
		assertTrue(body.getLastSurisuriTime() > 0);
	}
}
