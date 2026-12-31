package org.simyukkuri.entity.core.living.yukkuri;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.simyukkuri.util.WorldTestHelper;

class YukkuriShitDelegateTest {
	@BeforeEach
	void setUp() {
		// 被テストコードが GameWorld.get() を参照するため、ワールドを自分で初期化する
		WorldTestHelper.resetWorld();
		WorldTestHelper.initializeMinimalWorld();
	}

	@Test
	void checkShitReturnsFalseForIdleBody() {
		StubBody body = new StubBody();
		body.setUnBirth(false);
		body.setShit(0);
		body.setSleeping(false);
		body.setEating(false);
		body.setPeropero(false);
		body.setSukkiri(false);
		body.setPacked(false);
		body.setExciting(false);
		body.setMelt(false);

		assertFalse(new YukkuriShitDelegate(body).checkShit());
	}
}
