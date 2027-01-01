package org.simyukkuri.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.TexturePaint;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.simyukkuri.SimYukkuri;
import org.simyukkuri.engine.World;
import org.simyukkuri.entity.core.Entity;
import org.simyukkuri.entity.core.effect.Effect;
import org.simyukkuri.entity.core.living.yukkuri.Yukkuri;
import org.simyukkuri.entity.core.living.yukkuri.YukkuriSpriteDelegate;
import org.simyukkuri.entity.core.living.yukkuri.impl.Marisa;
import org.simyukkuri.entity.core.world.bodylinked.Okazari;
import org.simyukkuri.entity.core.world.bodylinked.Okazari.OkazariType;
import org.simyukkuri.entity.core.world.item.Food;
import org.simyukkuri.entity.core.world.item.MachinePress;
import org.simyukkuri.entity.core.world.item.Toilet;
import org.simyukkuri.entity.core.world.mobile.Shit;
import org.simyukkuri.enums.AgeState;
import org.simyukkuri.enums.Direction;
import org.simyukkuri.enums.ImageCode;
import org.simyukkuri.enums.Numbering;
import org.simyukkuri.enums.Type;
import org.simyukkuri.enums.YukkuriRank;
import org.simyukkuri.field.impl.Barrier;
import org.simyukkuri.field.impl.Farm;
import org.simyukkuri.field.impl.Pool;
import org.simyukkuri.system.BasicStrokeEx;
import org.simyukkuri.system.IconPool;
import org.simyukkuri.system.Sprite;
import org.simyukkuri.system.WorldState;
import org.simyukkuri.util.GameWorld;
import org.simyukkuri.util.WorldTestHelper;
import org.simyukkuri.visual.TerrainBillboard;

/**
 * Phase 2 U3 の本番コンシューマ ({@link SnapshotRenderer}) のピクセルゴールデン比較。
 *
 * <p>同一ワールドを従来経路 ({@link Renderer}、EDT がロック内で全解決) と
 * スナップショット経路 ({@link SnapshotBuilder} → {@link SnapshotExchange} →
 * {@link SnapshotRenderer}、EDT は blit のみ) で描き、最終キャンバスが
 * ピクセル完全一致することを確認する。U2 のテスト専用コンシューマではなく
 * 本番の描画入口を通すため、消費側の実装差異も検出できる。
 *
 * <p>地形・テクスチャ・カーソルアイコン等の静的状態はテスト画像へ差し替え、
 * テスト終了時に復元する。フォールバック (DTO 無し / 世代不一致) の検証は
 * 共有交換器の初期状態に依存するため、メソッド順序を固定して先行させる。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class SnapshotRendererPixelTest {

	private static final int IMG_W = 46;
	private static final int IMG_H = 34;

	private static Object savedMarisaPack;
	private static Object savedMarisaOffset;
	private static BufferedImage[] savedShadowImages;
	private static int[] savedShadowImgH;
	private static BufferedImage[] savedCursorImages;
	private static Object savedBackGround;
	private static Object savedBgXform;
	private static Object savedSkyColor;
	private static Object savedFloorList;
	private static Object savedStructList;
	private static Object savedCeilingList;
	private static Object savedFarmTexture;
	private static Object savedPoolTexture;

	/** テスト用うんうん。固定画像を返す。 */
	private static class TestShit extends Shit {
		private static final long serialVersionUID = 1L;

		@Override
		public BufferedImage getImage() {
			return makePatternImage(11);
		}

		@Override
		public BufferedImage getShadowImage() {
			return makePatternImage(12);
		}
	}

	/** テスト用フード。2 レイヤーの固定画像を返す。 */
	private static class TestFood extends Food {
		private static final long serialVersionUID = 1L;

		@Override
		public int getImageLayer(BufferedImage[] layer) {
			layer[0] = makePatternImage(21);
			layer[1] = makePatternImage(22);
			return 2;
		}

		@Override
		public BufferedImage getShadowImage() {
			return makePatternImage(23);
		}
	}

	/** テスト用プレス。1 レイヤーの固定画像を返す。 */
	private static class TestMachinePress extends MachinePress {
		private static final long serialVersionUID = 1L;

		@Override
		public int getImageLayer(BufferedImage[] layer) {
			layer[0] = makePatternImage(31);
			return 1;
		}
	}

	/** テスト用トイレ (プラットフォーム)。1 レイヤーの固定画像を返す。 */
	private static class TestToilet extends Toilet {
		private static final long serialVersionUID = 1L;

		@Override
		public int getImageLayer(BufferedImage[] layer) {
			layer[0] = makePatternImage(41);
			return 1;
		}
	}

	/**
	 * テスト用パネル。headless 環境では {@code Component.getMousePosition()} が
	 * 例外を投げるため、マウス無し (null) に固定する。本番は表示中ウィンドウで
	 * 描くため、この制約はテスト環境だけのもの。
	 */
	private static class TestPane extends MyPane {
		private static final long serialVersionUID = 1L;

		@Override
		public java.awt.Point getMousePosition() {
			return null;
		}
	}

	/** テスト用エフェクト。固定画像を返す。 */
	private static class TestEffect extends Effect {
		private static final long serialVersionUID = 1L;

		@Override
		public BufferedImage getImage() {
			return makePatternImage(51);
		}
	}

	@BeforeAll
	public static void setUpClass() throws Exception {
		System.setProperty("java.awt.headless", "true");
		WorldTestHelper.resetStates();
		WorldTestHelper.initializeMinimalWorld();
		WorldTestHelper.initializeStandardTranslate200();

		savedMarisaPack = injectPack(Marisa.class);
		savedMarisaOffset = getStatic(Marisa.class, "directionOffset");
		injectDirectionOffset(Marisa.class);

		savedShadowImages = YukkuriSpriteDelegate.getShadowImages();
		savedShadowImgH = YukkuriSpriteDelegate.getShadowImgH();
		BufferedImage[] shadows = new BufferedImage[3];
		for (int i = 0; i < shadows.length; i++) {
			BufferedImage img = new BufferedImage(40, 12, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = img.createGraphics();
			g.setColor(new Color(10, 10, 10, 90 + i * 40));
			g.fillRect(0, 0, 40, 12);
			g.dispose();
			shadows[i] = img;
		}
		YukkuriSpriteDelegate.setShadowImages(shadows);
		YukkuriSpriteDelegate.setShadowImgH(new int[] { 5, 7, 9 });

		Field cursorField = IconPool.class.getDeclaredField("cursorIconImage");
		cursorField.setAccessible(true);
		BufferedImage[] cursor = (BufferedImage[]) cursorField.get(null);
		savedCursorImages = cursor.clone();
		for (int i = 0; i < cursor.length; i++) {
			cursor[i] = makePatternImage(600 + i);
		}

		savedBackGround = getStatic(TerrainField.class, "backGround");
		savedBgXform = getStatic(TerrainField.class, "bgXform");
		savedSkyColor = getStatic(TerrainField.class, "skyColor");
		savedFloorList = getStatic(TerrainField.class, "floorList");
		savedStructList = getStatic(TerrainField.class, "structList");
		savedCeilingList = getStatic(TerrainField.class, "ceilingList");
		setStatic(TerrainField.class, "backGround", makePatternImage(500));
		setStatic(TerrainField.class, "bgXform", new AffineTransform());
		setStatic(TerrainField.class, "skyColor", new java.awt.LinearGradientPaint[4]);
		java.util.List<TerrainBillboard> floors = new java.util.LinkedList<TerrainBillboard>();
		TerrainBillboard floor = new TerrainBillboard(makePatternImage(501));
		floor.trans(60, 520);
		floors.add(floor);
		setStatic(TerrainField.class, "floorList", floors);
		java.util.List<TerrainBillboard> structs = new java.util.LinkedList<TerrainBillboard>();
		TerrainBillboard struct = new TerrainBillboard(makePatternImage(502));
		struct.trans(620, 90);
		structs.add(struct);
		setStatic(TerrainField.class, "structList", structs);
		java.util.List<TerrainBillboard> ceilings = new java.util.LinkedList<TerrainBillboard>();
		TerrainBillboard ceiling = new TerrainBillboard(makePatternImage(503));
		ceiling.trans(240, 30);
		ceilings.add(ceiling);
		setStatic(TerrainField.class, "ceilingList", ceilings);

		savedFarmTexture = getStatic(Farm.class, "texture");
		savedPoolTexture = getStatic(Pool.class, "texture");
		setStatic(Farm.class, "texture", new TexturePaint(makePatternImage(700),
				new Rectangle(0, 0, IMG_W, IMG_H)));
		setStatic(Pool.class, "texture", new TexturePaint(makePatternImage(701),
				new Rectangle(0, 0, IMG_W, IMG_H)));

		MyPane.setEnableTarget(true);
	}

	@AfterAll
	public static void tearDownClass() throws Exception {
		MyPane.setSelectedYukkuri(null);
		MyPane.setEnableTarget(false);
		setStatic(Marisa.class, "imagePack", savedMarisaPack);
		setStatic(Marisa.class, "directionOffset", savedMarisaOffset);
		YukkuriSpriteDelegate.setShadowImages(savedShadowImages);
		YukkuriSpriteDelegate.setShadowImgH(savedShadowImgH);
		Field cursorField = IconPool.class.getDeclaredField("cursorIconImage");
		cursorField.setAccessible(true);
		BufferedImage[] cursor = (BufferedImage[]) cursorField.get(null);
		System.arraycopy(savedCursorImages, 0, cursor, 0, cursor.length);
		setStatic(TerrainField.class, "backGround", savedBackGround);
		setStatic(TerrainField.class, "bgXform", savedBgXform);
		setStatic(TerrainField.class, "skyColor", savedSkyColor);
		setStatic(TerrainField.class, "floorList", savedFloorList);
		setStatic(TerrainField.class, "structList", savedStructList);
		setStatic(TerrainField.class, "ceilingList", savedCeilingList);
		setStatic(Farm.class, "texture", savedFarmTexture);
		setStatic(Pool.class, "texture", savedPoolTexture);
		WorldTestHelper.resetStates();
		WorldTestHelper.initializeMinimalWorld();
	}

	private static Object getStatic(Class<?> clazz, String fieldName) throws Exception {
		Field field = clazz.getDeclaredField(fieldName);
		field.setAccessible(true);
		return field.get(null);
	}

	private static void setStatic(Class<?> clazz, String fieldName, Object value) throws Exception {
		Field field = clazz.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(null, value);
	}

	private static Object injectPack(Class<?> clazz) throws Exception {
		Object saved = getStatic(clazz, "imagePack");
		BufferedImage[][][][] pack =
				new BufferedImage[YukkuriRank.values().length][ImageCode.values().length][2][3];
		for (int rank = 0; rank < pack.length; rank++) {
			for (int type = 0; type < pack[rank].length; type++) {
				for (int dir = 0; dir < 2; dir++) {
					for (int age = 0; age < 3; age++) {
						pack[rank][type][dir][age] = makePatternImage(type * 100 + dir * 10 + age);
					}
				}
			}
		}
		setStatic(clazz, "imagePack", pack);
		return saved;
	}

	private static void injectDirectionOffset(Class<?> clazz) throws Exception {
		int[][] offset = new int[ImageCode.values().length][2];
		for (int i = 0; i < offset.length; i++) {
			offset[i][0] = 1;
			offset[i][1] = 1;
		}
		setStatic(clazz, "directionOffset", offset);
	}

	/** seed で模様が変わる判別用画像。非対称模様で反転・位置ずれも検出する。 */
	private static BufferedImage makePatternImage(int seed) {
		BufferedImage img = new BufferedImage(IMG_W, IMG_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		int r = 40 + (seed * 37) % 200;
		int gg = 40 + (seed * 91) % 200;
		int b = 40 + (seed * 53) % 200;
		g.setColor(new Color(r, gg, b, 255));
		g.fillRect(0, 0, IMG_W, IMG_H);
		g.setColor(new Color(255 - r, 255 - gg, 255 - b, 255));
		g.drawLine(0, 0, IMG_W - 1, IMG_H - 1);
		g.drawLine(0, IMG_H - 1, IMG_W - 1, 0);
		g.drawRect(0, 0, IMG_W - 1, IMG_H - 1);
		g.fillRect(0, 0, 11, 6);
		g.fillRect(IMG_W - 8, IMG_H - 12, 8, 12);
		g.dispose();
		return img;
	}

	private static void installSprites(Yukkuri body) {
		Sprite[] base = new Sprite[3];
		Sprite[] expand = new Sprite[3];
		Sprite[] braid = new Sprite[3];
		for (int i = 0; i < 3; i++) {
			base[i] = new Sprite(100, 80, Sprite.PIVOT_CENTER_BOTTOM);
			expand[i] = new Sprite(100, 80, Sprite.PIVOT_CENTER_BOTTOM);
			braid[i] = new Sprite(64, 44, Sprite.PIVOT_CENTER_BOTTOM);
		}
		body.setSpriteSet(base);
		body.setExpandSpr(expand);
		body.setBraidSpr(braid);
	}

	private static Marisa createMarisa() {
		Marisa body = new Marisa();
		body.setObjId(Numbering.INSTANCE.numberingObjId());
		body.setUniqueId(Numbering.INSTANCE.numberingYukkuriId());
		installSprites(body);
		body.setX(300);
		body.setY(350);
		body.setZ(0);
		body.setAgeState(AgeState.ADULT);
		body.setDirection(Direction.LEFT);
		body.setOkazaris(new Okazari(body, OkazariType.DEFAULT));
		return body;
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

	/** フルフレーム比較用のワールドを構築する (全レイヤー + 図形 + バリア + ゆっくり)。 */
	private static World buildFullWorld() throws Exception {
		World world = new World(0, 0);
		GameWorld.set(world);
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

		map.getFarms().add(new Farm(0, 0, 200, 150));
		map.getPools().add(new Pool(250, 250, 420, 380));

		Barrier barrier = new Barrier();
		barrier.setFieldPos(10, 20, 300, 400);
		Field colorField = Barrier.class.getDeclaredField("color");
		colorField.setAccessible(true);
		colorField.set(barrier, new Color4y(10, 20, 30, 255));
		map.getBarriers().add(barrier);

		Marisa marisa = createMarisa();
		marisa.setPinned(true);
		marisa.setMessageBuffer("hello");
		marisa.setMessageTextSize(12);
		marisa.setMessageBoxColor(new Color4y(200, 210, 220, 230));
		marisa.setMessageLineColor(new Color4y(20, 30, 40, 255));
		marisa.setMessageWindowStroke(new BasicStrokeEx(2.0f));
		map.getYukkuriRegistry().put(Integer.valueOf(marisa.getUniqueId()), marisa);
		return world;
	}

	private static MyPane newPane() {
		MyPane pane = new TestPane();
		pane.setRenderScale(RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		pane.createBackBuffer();
		return pane;
	}

	private static BufferedImage newCanvas() {
		return new BufferedImage(Translate.getCanvasW(), Translate.getCanvasH(),
				BufferedImage.TYPE_INT_ARGB);
	}

	/** 従来経路で 1 フレーム描く (SnapshotBuilder は無効 = デフォルト)。 */
	private static BufferedImage renderLegacyFrame() {
		MyPane pane = newPane();
		BufferedImage canvas = newCanvas();
		Graphics2D g2 = canvas.createGraphics();
		new Renderer().render(pane, g2);
		g2.dispose();
		return canvas;
	}

	/** スナップショット経路で 1 フレーム描く (実ビルダー → 共有交換器 → 本番コンシューマ)。 */
	private static BufferedImage renderSnapshotFrame(World world) {
		SnapshotExchange exchange = SnapshotExchange.getInstance();
		FrameSnapshot buffer = exchange.acquireWriteBuffer();
		assertTrue(buffer != null, "書き込みバッファが使用中で構築を見送った");
		new SnapshotBuilder().buildInto(buffer, world);
		exchange.publish(buffer);
		MyPane pane = newPane();
		BufferedImage canvas = newCanvas();
		Graphics2D g2 = canvas.createGraphics();
		new SnapshotRenderer().render(pane, g2);
		g2.dispose();
		return canvas;
	}

	private static void assertPixelEqual(String caseName, BufferedImage legacy, BufferedImage dto,
			int minDrawn) {
		int mismatches = 0;
		int firstX = -1;
		int firstY = -1;
		int drawn = 0;
		for (int y = 0; y < legacy.getHeight(); y++) {
			for (int x = 0; x < legacy.getWidth(); x++) {
				int a = legacy.getRGB(x, y);
				int b = dto.getRGB(x, y);
				if (a != 0) {
					drawn++;
				}
				if (a != b) {
					if (mismatches == 0) {
						firstX = x;
						firstY = y;
					}
					mismatches++;
				}
			}
		}
		assertTrue(drawn > minDrawn, caseName + ": 従来経路の描画ピクセルが少なすぎる (" + drawn
				+ ")。検証が空転している可能性がある");
		assertEquals(0, mismatches, caseName + ": ピクセル不一致 " + mismatches
				+ " 件、最初の不一致は (" + firstX + ", " + firstY + ")");
	}

	private static void assertBlank(String caseName, BufferedImage canvas) {
		for (int y = 0; y < canvas.getHeight(); y++) {
			for (int x = 0; x < canvas.getWidth(); x++) {
				assertEquals(0, canvas.getRGB(x, y),
						caseName + ": (" + x + ", " + y + ") に描画が残っている");
			}
		}
	}

	@Test
	@Order(1)
	@DisplayName("フォールバック: DTO がまだ無い場合は何も描かない (設計 §5.5)")
	public void testNoSnapshotDrawsNothing() {
		MyPane pane = newPane();
		BufferedImage canvas = newCanvas();
		Graphics2D g2 = canvas.createGraphics();
		new SnapshotRenderer().render(pane, g2);
		g2.dispose();
		assertBlank("noSnapshot", canvas);
	}

	@Test
	@Order(2)
	@DisplayName("フォールバック: 世界世代が合わない DTO は描かない (設計 §5.5)")
	public void testStaleGenerationSkipped() throws Exception {
		World world = buildFullWorld();
		SnapshotExchange exchange = SnapshotExchange.getInstance();
		FrameSnapshot buffer = exchange.acquireWriteBuffer();
		assertTrue(buffer != null, "書き込みバッファが使用中で構築を見送った");
		new SnapshotBuilder().buildInto(buffer, world);
		exchange.publish(buffer);
		exchange.incrementWorldGeneration();
		MyPane pane = newPane();
		BufferedImage canvas = newCanvas();
		Graphics2D g2 = canvas.createGraphics();
		new SnapshotRenderer().render(pane, g2);
		g2.dispose();
		assertBlank("staleGeneration", canvas);
	}

	@Test
	@DisplayName("フルフレーム一致: 全レイヤー + 図形 + バリア + ピン留め + 吹き出し")
	public void testFullFrameMatchesLegacy() throws Exception {
		World world = buildFullWorld();
		BufferedImage legacy = renderLegacyFrame();
		BufferedImage snapshot = renderSnapshotFrame(world);
		assertPixelEqual("fullFrame", legacy, snapshot, 10000);
	}

	@Test
	@DisplayName("選択マーカー: DTO の選択ヘッダから従来式どおりの位置に描かれる")
	public void testSelectedMarker() {
		Marisa body = createMarisa();
		MyPane.setSelectedYukkuri(body);
		try {
			FrameSnapshot snapshot = new FrameSnapshot();
			snapshot.reset(1L, 0);
			snapshot.setSelected(body.getUniqueId(), 100, 120, 80, 60, 1);

			MyPane pane = newPane();
			new SnapshotRenderer().drawBackBufferOverlays(pane, snapshot, null);
			BufferedImage actual = pane.getBackBufferImage();

			BufferedImage expected = new BufferedImage(actual.getWidth(), actual.getHeight(),
					BufferedImage.TYPE_INT_ARGB);
			Graphics2D g2 = expected.createGraphics();
			g2.setColor(Color.BLACK);
			g2.fillRect(0, 0, expected.getWidth(), expected.getHeight());
			java.awt.Image[] select = IconPool.getCursorIconImageArray();
			int st = IconPool.CursorIcon.SEL_0.ordinal();
			g2.drawImage(select[st + 1], 100 + (80 >> 1) - 12, 120 + 60 + 2, null);
			g2.dispose();
			assertPixelEqual("selectedMarker", expected, actual, 10);
		} finally {
			MyPane.setSelectedYukkuri(null);
		}
	}

	@Test
	@DisplayName("吹き出し: DTO のメッセージが従来経路と同じ手順で描かれる")
	public void testMessage() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		int boxArgb = new Color(200, 210, 220, 230).getRGB();
		int lineArgb = new Color(20, 30, 40, 255).getRGB();
		snapshot.addMessage("hello", 300, 200, 12, boxArgb, lineArgb, new BasicStrokeEx(2.0f));

		MyPane pane = newPane();
		BufferedImage actual = newCanvas();
		Graphics2D g2 = actual.createGraphics();
		g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
		g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
				RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		new SnapshotRenderer().drawScreenOverlays(pane, g2, snapshot, null);
		g2.dispose();

		// 従来経路の再現: Renderer の吹き出し節の文をそのまま写す
		MyPane legacyPane = newPane();
		BufferedImage expected = newCanvas();
		Graphics2D lg2 = expected.createGraphics();
		lg2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
		lg2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
				RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		Rectangle4y dispArea = Translate.getDisplayArea();
		lg2.drawImage(legacyPane.getBackBufferImage(), 0, 0, Translate.getCanvasW(),
				Translate.getCanvasH(), dispArea.getX(), dispArea.getY(),
				dispArea.getX() + dispArea.getWidth(), dispArea.getY() + dispArea.getHeight(),
				legacyPane);
		lg2.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 12));
		int width = Math.min("hello".length(), MyPane.MSG_BOX_CHAR_NUM) * 12;
		int height = legacyPane.drawStringMultiLine(lg2, "hello", 0, 0, width, false);
		Translate.transFieldToCanvas(300, 200, legacyPane.getPosTmp());
		int wx = legacyPane.getPosTmp()[0] + 14;
		int wy = legacyPane.getPosTmp()[1] - height - 4;
		lg2.setColor(new Color(boxArgb, true));
		lg2.fillRoundRect(wx, wy, width + 8, height + 8, 8, 8);
		lg2.setColor(new Color(lineArgb, true));
		lg2.setStroke(new BasicStrokeEx(2.0f));
		lg2.drawRoundRect(wx, wy, width + 8, height + 8, 8, 8);
		lg2.setStroke(MyPane.getDefaultStroke());
		lg2.setColor(new Color(lineArgb, true));
		legacyPane.drawStringMultiLine(lg2, "hello", wx + 4, wy + 4, width, true);
		lg2.setFont(MyPane.getDefaultFont());
		lg2.dispose();
		assertPixelEqual("message", expected, actual, 100);
	}

	/** render 実行用のデーモンスレッド executor (ブロック検証用)。 */
	private static ExecutorService newRenderExecutor() {
		return Executors.newSingleThreadExecutor(runnable -> {
			Thread thread = new Thread(runnable, "snapshot-render-test");
			thread.setDaemon(true);
			return thread;
		});
	}

	@Test
	@Order(90)
	@DisplayName("ロック競合: 未選択なら他スレッドがロックを保持していても render はブロックされない")
	public void testRenderDoesNotBlockWithoutSelection() throws Exception {
		MyPane.setSelectedYukkuri(null);
		// ステータス更新を通過した後の描画は世代不一致で打ち切る
		// (ロック競合の有無だけを切り分けるため)
		SnapshotExchange.getInstance().incrementWorldGeneration();
		ExecutorService executor = newRenderExecutor();
		try {
			MyPane pane = newPane();
			BufferedImage canvas = newCanvas();
			Graphics2D g2 = canvas.createGraphics();
			Future<?> future;
			synchronized (SimYukkuri.lock) {
				future = executor.submit(() -> {
					new SnapshotRenderer().render(pane, g2);
					return null;
				});
				// ロックを保持したまま完了を待つ。旧実装 (無条件にロック取得)
				// ではここでタイムアウトする
				future.get(10, TimeUnit.SECONDS);
			}
			g2.dispose();
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	@Order(91)
	@DisplayName("ロック競合: 選択中なら render はロック取得を待ち、除去済み選択は解除される")
	public void testRenderWaitsForLockWithSelectionAndClearsRemoved() throws Exception {
		Marisa body = createMarisa();
		body.setRemoved(true);
		MyPane.setSelectedYukkuri(body);
		ExecutorService executor = newRenderExecutor();
		try {
			MyPane pane = newPane();
			BufferedImage canvas = newCanvas();
			Graphics2D g2 = canvas.createGraphics();
			Future<?> future;
			synchronized (SimYukkuri.lock) {
				future = executor.submit(() -> {
					new SnapshotRenderer().render(pane, g2);
					return null;
				});
				// 選択がある限り render はステータス更新のロック待ちで
				// ブロックされるはず (前段チェックで素通りしないことの確認)
				assertThrows(TimeoutException.class,
						() -> future.get(1500, TimeUnit.MILLISECONDS));
			}
			// ロック解放後は完了し、除去済みの選択が解除されているはず
			future.get(10, TimeUnit.SECONDS);
			g2.dispose();
			assertNull(MyPane.getSelectedYukkuri(),
					"除去済みの選択個体が選択解除されていない");
		} finally {
			MyPane.setSelectedYukkuri(null);
			executor.shutdownNow();
		}
	}
}
