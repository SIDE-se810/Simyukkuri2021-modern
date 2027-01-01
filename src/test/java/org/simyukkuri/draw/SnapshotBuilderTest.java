package org.simyukkuri.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.simyukkuri.draw.FrameSnapshot.DrawEntryList;
import org.simyukkuri.engine.World;
import org.simyukkuri.entity.core.Entity;
import org.simyukkuri.entity.core.effect.Effect;
import org.simyukkuri.entity.core.world.item.Food;
import org.simyukkuri.entity.core.world.item.MachinePress;
import org.simyukkuri.entity.core.world.item.Toilet;
import org.simyukkuri.entity.core.world.mobile.Shit;
import org.simyukkuri.enums.Type;
import org.simyukkuri.field.impl.Barrier;
import org.simyukkuri.field.impl.Farm;
import org.simyukkuri.system.WorldState;
import org.simyukkuri.util.GameEnvironment;
import org.simyukkuri.util.WorldTestHelper;

public class SnapshotBuilderTest {

	private static final BufferedImage IMG_A = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
	private static final BufferedImage IMG_B = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
	private static final BufferedImage IMG_C = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
	private static final BufferedImage IMG_SHADOW = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);

	private static class TestShit extends Shit {
		private static final long serialVersionUID = 1L;

		@Override
		public BufferedImage getImage() {
			return IMG_A;
		}

		@Override
		public BufferedImage getShadowImage() {
			return IMG_SHADOW;
		}
	}

	private static class TestFood extends Food {
		private static final long serialVersionUID = 1L;

		@Override
		public int getImageLayer(BufferedImage[] layer) {
			layer[0] = IMG_B;
			layer[1] = IMG_C;
			return 2;
		}

		@Override
		public BufferedImage getShadowImage() {
			return IMG_SHADOW;
		}
	}

	private static class TestMachinePress extends MachinePress {
		private static final long serialVersionUID = 1L;

		@Override
		public int getImageLayer(BufferedImage[] layer) {
			layer[0] = IMG_B;
			return 1;
		}
	}

	private static class TestToilet extends Toilet {
		private static final long serialVersionUID = 1L;

		@Override
		public int getImageLayer(BufferedImage[] layer) {
			layer[0] = IMG_C;
			return 1;
		}
	}

	private static class TestEffect extends Effect {
		private static final long serialVersionUID = 1L;

		@Override
		public BufferedImage getImage() {
			return IMG_A;
		}
	}

	@BeforeAll
	public static void setUpClass() {
		System.setProperty("java.awt.headless", "true");
		WorldTestHelper.initializeMinimalWorld();
		// Farm 等のコンストラクタが使う変換テーブル (fieldToMapY 等) まで揃える
		WorldTestHelper.initializeStandardTranslate200();
	}

	private static void place(Entity entity, Type type, int x, int y, int z, int w, int h,
			int pivX, int pivY, int objId) {
		entity.setObjType(type);
		entity.setX(x);
		entity.setY(y);
		entity.setZ(z);
		entity.setW(w);
		entity.setH(h);
		entity.setPivotX(pivX);
		entity.setPivotY(pivY);
		entity.setObjId(objId);
	}

	private static int[] expectedRect(Entity entity) {
		int sizeW = Translate.transSize(entity.getW());
		int sizeH = Translate.transSize(entity.getH());
		int pivX = Translate.transSize(entity.getPivotX());
		int pivY = Translate.transSize(entity.getPivotY());
		Point4y point = new Point4y();
		Translate.translate(entity.getX(), entity.getY(), point);
		return new int[] { point.getX() - pivX, point.getY() - pivY, sizeW, sizeH };
	}

	private static List<Integer> entryIndexesOf(DrawEntryList list, int ownerId) {
		List<Integer> result = new ArrayList<Integer>();
		for (int i = 0; i < list.getCount(); i++) {
			if (list.getOwnerId(i) == ownerId) {
				result.add(Integer.valueOf(i));
			}
		}
		return result;
	}

	@Test
	@DisplayName("既知状態から期待どおりの描画エントリ列が構築される")
	public void testBuildIntoKnownState() throws Exception {
		World world = new World(0, 0);
		WorldState map = world.getCurrentWorldState();

		TestShit shit = new TestShit();
		place(shit, Type.SHIT, 100, 500, 10, 40, 30, 20, 30, 9101);
		map.getShit().put(Integer.valueOf(9101), shit);

		TestFood food = new TestFood();
		place(food, Type.OBJECT, 200, 300, 20, 50, 40, 25, 40, 9102);
		map.getFoods().put(Integer.valueOf(9102), food);

		TestMachinePress press = new TestMachinePress();
		place(press, Type.FIX_OBJECT, 150, 100, 0, 60, 60, 30, 60, 9103);
		map.getMachinePresses().put(Integer.valueOf(9103), press);

		TestToilet toilet = new TestToilet();
		place(toilet, Type.PLATFORM, 50, 50, 0, 70, 50, 35, 50, 9104);
		map.getToilets().put(Integer.valueOf(9104), toilet);

		TestEffect effect = new TestEffect();
		place(effect, Type.LIGHT_EFFECT, 120, 150, 30, 16, 16, 8, 16, 9105);
		map.getSortedEffects().put(Integer.valueOf(9105), effect);

		TestEffect front = new TestEffect();
		place(front, Type.LIGHT_EFFECT, 10, 10, 0, 16, 16, 8, 16, 9106);
		map.getFrontEffects().put(Integer.valueOf(9106), front);

		Farm farm = new Farm(0, 0, 200, 150);
		map.getFarms().add(farm);

		Barrier barrier = new Barrier();
		barrier.setFieldPos(10, 20, 300, 400);
		Field colorField = Barrier.class.getDeclaredField("color");
		colorField.setAccessible(true);
		colorField.set(barrier, new Color4y(10, 20, 30, 255));
		map.getBarriers().add(barrier);

		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(7L, 3);
		new SnapshotBuilder().buildInto(snapshot, world);

		// ヘッダ
		assertEquals(7L, snapshot.getSeq());
		assertEquals(3, snapshot.getWorldGeneration());
		assertEquals(GameEnvironment.getDayState().ordinal(), snapshot.getDayState());
		assertFalse(snapshot.isHoldItem());
		assertEquals(-1, snapshot.getSelectedId());
		assertTrue(snapshot.getHitEntries().getCount() >= 4);
		assertEquals(9101, snapshot.getHitEntries().getValue(0, FrameSnapshot.HIT_SOURCE));
		assertEquals(9104, snapshot.getPlatformHitEntries().getValue(0, FrameSnapshot.HIT_SOURCE));

		// 画像テーブルは 4 枚に寄せられる (影は共有)
		assertEquals(4, snapshot.getImages().size());
		assertTrue(snapshot.getImages().contains(IMG_A));
		assertTrue(snapshot.getImages().contains(IMG_B));
		assertTrue(snapshot.getImages().contains(IMG_C));
		assertTrue(snapshot.getImages().contains(IMG_SHADOW));

		// プラットフォーム: トイレ 1 件
		DrawEntryList platforms = snapshot.getPlatforms();
		assertEquals(1, platforms.getCount());
		assertEquals(9104, platforms.getOwnerId(0));
		assertEquals(FrameSnapshot.KIND_BLIT, platforms.getKind(0));
		int[] toiletRect = expectedRect(toilet);
		assertEquals(toiletRect[0], platforms.getX(0));
		assertEquals(toiletRect[1], platforms.getY(0));
		assertEquals(toiletRect[2], platforms.getW(0));
		assertEquals(toiletRect[3], platforms.getH(0));
		assertSameImage(snapshot, platforms.getImageIndex(0), IMG_C);

		// ソート済み: Y 昇順に プレス (100) → エフェクト (150) → フード (300) → うんうん (500)
		DrawEntryList sorted = snapshot.getSortedEntries();
		List<Integer> owners = new ArrayList<Integer>();
		for (int i = 0; i < sorted.getCount(); i++) {
			if (sorted.getKind(i) != FrameSnapshot.KIND_BILLBOARD) {
				owners.add(Integer.valueOf(sorted.getOwnerId(i)));
			}
		}
		assertEquals(Arrays.asList(9103, 9105, 9102, 9102, 9102, 9101, 9101), owners);

		// プレス (FIX_OBJECT): 影なし・Z 補正なしの 1 レイヤー
		List<Integer> pressEntries = entryIndexesOf(sorted, 9103);
		assertEquals(1, pressEntries.size());
		int[] pressRect = expectedRect(press);
		int pressIndex = pressEntries.get(0).intValue();
		assertEquals(FrameSnapshot.KIND_BLIT, sorted.getKind(pressIndex));
		assertEquals(pressRect[1], sorted.getY(pressIndex));
		assertSameImage(snapshot, sorted.getImageIndex(pressIndex), IMG_B);

		// エフェクト: Z 補正後の 1 枚
		List<Integer> effectEntries = entryIndexesOf(sorted, 9105);
		assertEquals(1, effectEntries.size());
		int[] effectRect = expectedRect(effect);
		int effectIndex = effectEntries.get(0).intValue();
		assertEquals(effectRect[1] - Translate.translateZ(30), sorted.getY(effectIndex));
		assertSameImage(snapshot, sorted.getImageIndex(effectIndex), IMG_A);

		// フード (OBJECT): 影 (補正前) → レイヤー 2 枚 (Z 補正後)
		List<Integer> foodEntries = entryIndexesOf(sorted, 9102);
		assertEquals(3, foodEntries.size());
		int[] foodRect = expectedRect(food);
		int foodShadow = foodEntries.get(0).intValue();
		assertEquals(FrameSnapshot.KIND_SHADOW, sorted.getKind(foodShadow));
		assertEquals(foodRect[1], sorted.getY(foodShadow));
		int foodLayer0 = foodEntries.get(1).intValue();
		assertEquals(foodRect[1] - Translate.translateZ(20), sorted.getY(foodLayer0));
		assertSameImage(snapshot, sorted.getImageIndex(foodLayer0), IMG_B);
		int foodLayer1 = foodEntries.get(2).intValue();
		assertSameImage(snapshot, sorted.getImageIndex(foodLayer1), IMG_C);

		// うんうん: 影 (補正前) → 本体 (Z 補正後)。影の画像索引はフードと共有される
		List<Integer> shitEntries = entryIndexesOf(sorted, 9101);
		assertEquals(2, shitEntries.size());
		int[] shitRect = expectedRect(shit);
		int shitShadow = shitEntries.get(0).intValue();
		assertEquals(FrameSnapshot.KIND_SHADOW, sorted.getKind(shitShadow));
		assertEquals(shitRect[1], sorted.getY(shitShadow));
		assertEquals(sorted.getImageIndex(foodShadow), sorted.getImageIndex(shitShadow));
		int shitBody = shitEntries.get(1).intValue();
		assertEquals(shitRect[1] - Translate.translateZ(10), sorted.getY(shitBody));
		assertSameImage(snapshot, sorted.getImageIndex(shitBody), IMG_A);

		// 書き戻し: ビルダーが従来と同じ screenRect をエンティティへ残す
		assertEquals(shitRect[0], shit.getScreenRect().getX());
		assertEquals(shitRect[1], shit.getScreenRect().getY());
		assertEquals(shitRect[2], shit.getScreenRect().getWidth());
		assertEquals(shitRect[3], shit.getScreenRect().getHeight());

		// 前面エフェクト
		DrawEntryList frontEffects = snapshot.getFrontEffects();
		assertEquals(1, frontEffects.getCount());
		assertEquals(9106, frontEffects.getOwnerId(0));

		// フィールド図形: 畑 1 件 (テクスチャ未ロードのためペイント索引は -1)
		assertEquals(1, snapshot.getFieldShapeCount());
		assertEquals(FrameSnapshot.SHAPE_FILL_PAINT, snapshot.getFieldShapeValue(0, 0));
		assertEquals(-1, snapshot.getFieldShapeValue(0, 9));
		int[] farmX = new int[4];
		int[] farmY = new int[4];
		Translate.getPolygonPoint(farm.getFieldSx(), farm.getFieldSy(), farm.getFieldEx(),
				farm.getFieldEy(), farmX, farmY);
		assertEquals(farmX[0], snapshot.getFieldShapeValue(0, 1));
		assertEquals(farmY[0], snapshot.getFieldShapeValue(0, 2));
		assertEquals(farmX[2], snapshot.getFieldShapeValue(0, 5));
		assertEquals(farmY[2], snapshot.getFieldShapeValue(0, 6));

		// バリア: 直線 1 件、色は Color4y から ARGB 化される
		assertEquals(1, snapshot.getBarrierCount());
		assertEquals(FrameSnapshot.SHAPE_LINE_COLOR, snapshot.getBarrierValue(0, 0));
		assertEquals(10, snapshot.getBarrierValue(0, 1));
		assertEquals(20, snapshot.getBarrierValue(0, 2));
		assertEquals(300, snapshot.getBarrierValue(0, 3));
		assertEquals(400, snapshot.getBarrierValue(0, 4));
		assertEquals(new Color(10, 20, 30).getRGB(), snapshot.getBarrierValue(0, 10));
	}

	private static void assertSameImage(FrameSnapshot snapshot, int imageIndex, BufferedImage expected) {
		assertTrue(imageIndex >= 0);
		assertEquals(expected, snapshot.getImages().get(imageIndex));
	}
}
