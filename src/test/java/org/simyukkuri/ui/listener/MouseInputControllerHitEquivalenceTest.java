package org.simyukkuri.ui.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.simyukkuri.SimYukkuri;
import org.simyukkuri.draw.FrameSnapshot;
import org.simyukkuri.draw.Rectangle4y;
import org.simyukkuri.draw.RenderOrderComparator;
import org.simyukkuri.draw.Translate;
import org.simyukkuri.engine.World;
import org.simyukkuri.entity.core.Entity;
import org.simyukkuri.entity.core.living.yukkuri.Yukkuri;
import org.simyukkuri.entity.core.living.yukkuri.impl.Reimu;
import org.simyukkuri.entity.core.world.bodylinked.Stalk;
import org.simyukkuri.entity.core.world.item.BeltconveyorObj;
import org.simyukkuri.entity.core.world.mobile.Shit;
import org.simyukkuri.util.WorldTestHelper;

class MouseInputControllerHitEquivalenceTest {
	private static final int HIT_X = 20;
	private static final int HIT_Y = 30;
	private static final int HIT_W = 20;
	private static final int HIT_H = 20;
	private World world;
	private MouseInputController controller;

	@BeforeAll
	static void initWorld() {
		WorldTestHelper.initializeMinimalWorld();
		WorldTestHelper.initializeStandardTranslate200();
	}

	@BeforeEach
	void setUp() {
		world = new World(0, 0);
		SimYukkuri.world = world;
		world.getCurrentWorldState().getShit().clear();
		world.getCurrentWorldState().getYukkuriRegistry().clear();
		world.getCurrentWorldState().getStalks().clear();
		world.getCurrentWorldState().getBeltconveyorObjects().clear();
		controller = new MouseInputController(null);
	}

	@Test
	void overlappingEntitiesChooseSameFrontCandidateAndOffset() {
		Shit rear = addShit(8101, 100);
		Shit front = addShit(8102, 200);
		FrameSnapshot snapshot = snapshotOf(rear, front);

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		int legacyOffsetX = controller.getOxForTest();
		int legacyOffsetY = controller.getOyForTest();
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(front, legacy);
		assertSame(legacy, dto);
		assertEquals(legacyOffsetX, controller.getOxForTest());
		assertEquals(legacyOffsetY, controller.getOyForTest());
	}

	@Test
	void nonGrabbableFrontSourceFallsThroughToNextCandidate() {
		Shit rear = addShit(8111, 100);
		Shit front = addShit(8112, 200);
		front.setCanGrab(false);
		FrameSnapshot snapshot = snapshotOf(rear, front);

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(rear, legacy);
		assertSame(legacy, dto);
	}

	@Test
	void removedCandidateAfterSnapshotIsSkippedDuringRevalidation() {
		Shit rear = addShit(8121, 100);
		Shit front = addShit(8122, 200);
		FrameSnapshot snapshot = snapshotOf(rear, front);
		world.getCurrentWorldState().getShit().remove(Integer.valueOf(front.getObjId()));

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(rear, legacy);
		assertSame(legacy, dto);
	}

	@Test
	void beltPrimaryHitUsesItsScreenRectangle() {
		TestBelt belt = addBelt(8131, false);
		belt.setScreenRect(HIT_X, HIT_Y, HIT_W, HIT_H);
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.getHitEntries().add(beltEntry(belt, HIT_X, HIT_Y, HIT_W, HIT_H, false));

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(belt, legacy);
		assertSame(legacy, dto);
	}

	@Test
	void beltSecondaryHitUsesItsPolygon() {
		TestBelt belt = addBelt(8132, true);
		belt.setScreenRect(HIT_X + 40, HIT_Y + 40, HIT_W, HIT_H);
		FrameSnapshot snapshot = new FrameSnapshot();
		int[] entry = beltEntry(belt, HIT_X + 40, HIT_Y + 40, HIT_W, HIT_H, true);
		entry[FrameSnapshot.HIT_POLYGON] = HIT_X;
		entry[FrameSnapshot.HIT_POLYGON + 1] = HIT_Y;
		entry[FrameSnapshot.HIT_POLYGON + 2] = HIT_X + HIT_W;
		entry[FrameSnapshot.HIT_POLYGON + 3] = HIT_Y;
		entry[FrameSnapshot.HIT_POLYGON + 4] = HIT_X + HIT_W;
		entry[FrameSnapshot.HIT_POLYGON + 5] = HIT_Y + HIT_H;
		entry[FrameSnapshot.HIT_POLYGON + 6] = HIT_X;
		entry[FrameSnapshot.HIT_POLYGON + 7] = HIT_Y + HIT_H;
		snapshot.getPlatformHitEntries().add(entry);

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(belt, legacy);
		assertSame(legacy, dto);
	}

	@Test
	void secondaryScanKeepsLastMatchingPlatformInListOrder() {
		TestBelt first = addBelt(8141, true);
		TestBelt last = addBelt(8142, true);
		first.setScreenRect(HIT_X + 40, HIT_Y + 40, HIT_W, HIT_H);
		last.setScreenRect(HIT_X + 40, HIT_Y + 40, HIT_W, HIT_H);
		FrameSnapshot snapshot = new FrameSnapshot();
		List<org.simyukkuri.entity.core.world.WorldEntity> platforms = world.getPlatforms();
		for (org.simyukkuri.entity.core.world.WorldEntity platform : platforms) {
			int[] entry = beltEntry((BeltconveyorObj) platform, HIT_X + 40, HIT_Y + 40, HIT_W, HIT_H, true);
			setSquare(entry, HIT_X, HIT_Y);
			snapshot.getPlatformHitEntries().add(entry);
		}

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(last, legacy);
		assertSame(legacy, dto);
	}

	@Test
	void stalkModeResolvesBodyToStalkWithoutCheckingTargetGrabability() {
		Reimu body = addBody(8151, 9151);
		Stalk stalk = addStalk(8152);
		body.setStalks(new LinkedList<Stalk>(Collections.singletonList(stalk)));
		stalk.setCanGrab(false);
		body.setScreenRect(HIT_X + 40, HIT_Y + 40, HIT_W, HIT_H);
		stalk.setScreenRect(HIT_X, HIT_Y, HIT_W, HIT_H);
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.getHitEntries().add(relationEntry(body, body, stalk, true));

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, true);
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, true);

		assertSame(stalk, legacy);
		assertSame(legacy, dto);
	}

	@Test
	void normalModeResolvesStalkToPlantedBodyAndKeepsBodyOffset() {
		Reimu body = addBody(8161, 9161);
		Stalk stalk = addStalk(8162);
		stalk.setPlantYukkuri(body);
		body.setCanGrab(false);
		body.setScreenRect(HIT_X, HIT_Y, HIT_W, HIT_H);
		stalk.setScreenRect(HIT_X + 40, HIT_Y + 40, HIT_W, HIT_H);
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.getHitEntries().add(relationEntry(stalk, body, body, false));

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		int legacyOffsetX = controller.getOxForTest();
		int legacyOffsetY = controller.getOyForTest();
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(body, legacy);
		assertSame(legacy, dto);
		assertEquals(legacyOffsetX, controller.getOxForTest());
		assertEquals(legacyOffsetY, controller.getOyForTest());
	}

	@Test
	void stalkWithoutExistingParentResolvesToItself() {
		Stalk stalk = addStalk(8171);
		stalk.setPlantYukkuri(999999);
		stalk.setScreenRect(HIT_X, HIT_Y, HIT_W, HIT_H);
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.getHitEntries().add(relationEntry(stalk, stalk, stalk, false));

		Entity legacy = controller.getUpFrontForLegacyTest(HIT_X + 1, HIT_Y + 1, false);
		Entity dto = controller.getUpFrontForSnapshotTest(snapshot, HIT_X + 1, HIT_Y + 1, false);

		assertSame(stalk, legacy);
		assertSame(legacy, dto);
	}

	private Shit addShit(int id, int y) {
		Shit shit = new Shit();
		shit.setObjId(id);
		shit.setX(100);
		shit.setY(y);
		shit.setScreenRect(HIT_X, HIT_Y, HIT_W, HIT_H);
		world.getCurrentWorldState().getShit().put(Integer.valueOf(id), shit);
		return shit;
	}

	private TestBelt addBelt(int id, boolean secondaryContains) {
		TestBelt belt = new TestBelt(secondaryContains);
		belt.setObjId(id);
		world.getCurrentWorldState().getBeltconveyorObjects().put(Integer.valueOf(id), belt);
		return belt;
	}

	private Reimu addBody(int objId, int uniqueId) {
		Reimu body = new Reimu();
		body.setObjId(objId);
		body.setUniqueId(uniqueId);
		world.getCurrentWorldState().getYukkuriRegistry().put(Integer.valueOf(objId), body);
		return body;
	}

	private Stalk addStalk(int objId) {
		Stalk stalk = new Stalk();
		stalk.setObjId(objId);
		world.getCurrentWorldState().getStalks().put(Integer.valueOf(objId), stalk);
		return stalk;
	}

	private int[] relationEntry(Entity source, Entity normalTarget, Entity stalkTarget, boolean stalkMode) {
		int[] entry = new int[FrameSnapshot.HIT_STRIDE];
		entry[FrameSnapshot.HIT_SOURCE] = source.getObjId();
		entry[FrameSnapshot.HIT_CAN_GRAB] = source.isCanGrab() ? 1 : 0;
		Entity[] targets = { normalTarget, stalkTarget };
		int[] bases = { FrameSnapshot.HIT_NORMAL, FrameSnapshot.HIT_STALK };
		for (int i = 0; i < bases.length; i++) {
			Entity target = targets[i];
			Rectangle4y shape = new Rectangle4y();
			if (target instanceof Yukkuri) {
				((Yukkuri) target).getExpandShape(shape);
			} else {
				target.getBoundaryShape(shape);
			}
			int base = bases[i];
			Rectangle4y rect = target.getScreenRect();
			entry[base + FrameSnapshot.HIT_TARGET] = target.getObjId();
			entry[base + FrameSnapshot.HIT_X] = rect.getX();
			entry[base + FrameSnapshot.HIT_Y] = rect.getY();
			entry[base + FrameSnapshot.HIT_W] = rect.getWidth();
			entry[base + FrameSnapshot.HIT_H] = rect.getHeight();
			entry[base + FrameSnapshot.HIT_ORIGIN_X] = rect.getX() + Translate.transSize(shape.getX());
			entry[base + FrameSnapshot.HIT_ORIGIN_Y] = rect.getY() + Translate.transSize(shape.getY());
		}
		return entry;
	}

	private int[] beltEntry(BeltconveyorObj belt, int x, int y, int width, int height, boolean polygon) {
		int[] entry = new int[FrameSnapshot.HIT_STRIDE];
		entry[FrameSnapshot.HIT_SOURCE] = belt.getObjId();
		entry[FrameSnapshot.HIT_CAN_GRAB] = 1;
		entry[FrameSnapshot.HIT_KIND] = FrameSnapshot.HIT_KIND_POLYGON;
		for (int base : new int[] { FrameSnapshot.HIT_NORMAL, FrameSnapshot.HIT_STALK }) {
			entry[base + FrameSnapshot.HIT_TARGET] = belt.getObjId();
			entry[base + FrameSnapshot.HIT_X] = x;
			entry[base + FrameSnapshot.HIT_Y] = y;
			entry[base + FrameSnapshot.HIT_W] = width;
			entry[base + FrameSnapshot.HIT_H] = height;
		}
		return entry;
	}

	private static final class TestBelt extends BeltconveyorObj {
		private static final long serialVersionUID = 1L;
		private final boolean secondaryContains;

		TestBelt(boolean contains) {
			secondaryContains = contains;
		}

		@Override
		public boolean checkContain(int x, int y, boolean isField) {
			return secondaryContains;
		}
	}

	private FrameSnapshot snapshotOf(Shit... entities) {
		List<Entity> ordered = new LinkedList<Entity>();
		Collections.addAll(ordered, entities);
		Collections.sort(ordered, RenderOrderComparator.getInstance());
		FrameSnapshot snapshot = new FrameSnapshot();
		for (int i = ordered.size() - 1; i >= 0; i--) {
			Entity entity = ordered.get(i);
			Rectangle4y shape = new Rectangle4y();
			entity.getBoundaryShape(shape);
			int[] entry = new int[FrameSnapshot.HIT_STRIDE];
			entry[FrameSnapshot.HIT_SOURCE] = entity.getObjId();
			entry[FrameSnapshot.HIT_CAN_GRAB] = entity.isCanGrab() ? 1 : 0;
			entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_TARGET] = entity.getObjId();
			entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_X] = HIT_X;
			entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_Y] = HIT_Y;
			entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_W] = HIT_W;
			entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_H] = HIT_H;
			entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_ORIGIN_X] = HIT_X + Translate.transSize(shape.getX());
			entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_ORIGIN_Y] = HIT_Y + Translate.transSize(shape.getY());
			entry[FrameSnapshot.HIT_STALK + FrameSnapshot.HIT_TARGET] = entity.getObjId();
			entry[FrameSnapshot.HIT_STALK + FrameSnapshot.HIT_X] = HIT_X;
			entry[FrameSnapshot.HIT_STALK + FrameSnapshot.HIT_Y] = HIT_Y;
			entry[FrameSnapshot.HIT_STALK + FrameSnapshot.HIT_W] = HIT_W;
			entry[FrameSnapshot.HIT_STALK + FrameSnapshot.HIT_H] = HIT_H;
			entry[FrameSnapshot.HIT_STALK + FrameSnapshot.HIT_ORIGIN_X] = HIT_X + Translate.transSize(shape.getX());
			entry[FrameSnapshot.HIT_STALK + FrameSnapshot.HIT_ORIGIN_Y] = HIT_Y + Translate.transSize(shape.getY());
			snapshot.getHitEntries().add(entry);
		}
		return snapshot;
	}

	private void setSquare(int[] entry, int x, int y) {
		entry[FrameSnapshot.HIT_POLYGON] = x;
		entry[FrameSnapshot.HIT_POLYGON + 1] = y;
		entry[FrameSnapshot.HIT_POLYGON + 2] = x + HIT_W;
		entry[FrameSnapshot.HIT_POLYGON + 3] = y;
		entry[FrameSnapshot.HIT_POLYGON + 4] = x + HIT_W;
		entry[FrameSnapshot.HIT_POLYGON + 5] = y + HIT_H;
		entry[FrameSnapshot.HIT_POLYGON + 6] = x;
		entry[FrameSnapshot.HIT_POLYGON + 7] = y + HIT_H;
	}
}
