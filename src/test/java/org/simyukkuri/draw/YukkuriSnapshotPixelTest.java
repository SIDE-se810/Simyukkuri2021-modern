package org.simyukkuri.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.simyukkuri.draw.FrameSnapshot.DrawEntryList;
import org.simyukkuri.engine.World;
import org.simyukkuri.entity.core.Entity;
import org.simyukkuri.entity.core.attachment.Attachment;
import org.simyukkuri.entity.core.living.yukkuri.Yukkuri;
import org.simyukkuri.entity.core.living.yukkuri.YukkuriSpriteDelegate;
import org.simyukkuri.entity.core.living.yukkuri.impl.Marisa;
import org.simyukkuri.entity.core.living.yukkuri.impl.Remirya;
import org.simyukkuri.entity.core.world.bodylinked.Okazari;
import org.simyukkuri.entity.core.world.bodylinked.Okazari.OkazariType;
import org.simyukkuri.enums.AgeState;
import org.simyukkuri.enums.BurialState;
import org.simyukkuri.enums.CriticalDamageType;
import org.simyukkuri.enums.Direction;
import org.simyukkuri.enums.HairState;
import org.simyukkuri.enums.ImageCode;
import org.simyukkuri.enums.Numbering;
import org.simyukkuri.enums.TickResult;
import org.simyukkuri.enums.YukkuriRank;
import org.simyukkuri.enums.YukkuriType;
import org.simyukkuri.system.BasicStrokeEx;
import org.simyukkuri.system.Sprite;
import org.simyukkuri.util.GameWorld;
import org.simyukkuri.util.WorldTestHelper;
import org.simyukkuri.util.YukkuriUtil;

/**
 * Phase 2 U2 のピクセルゴールデン比較。
 *
 * <p>同一に構成した 2 体のゆっくりを用意し、一方を従来経路
 * ({@link Renderer} の YUKKURI 節 + {@link YukkuriUtil#drawYukkuri} を
 * テスト側で再現した描画)、もう一方をスナップショット・ビルダーの
 * DTO から再構成した描画で描き、結果のピクセルが完全一致することを確認する。
 * DTO の消費 (blit) はテスト専用の実装で、U3 の本実装とは独立。
 * あわせて screenRect 等の書き戻しが両経路で一致することも確認する。
 *
 * <p>画像は種別クラス (Marisa / Remirya) の静的 imagePack へ、
 * ImageCode・方向・年齢状態ごとに模様の異なるテスト画像を差し込んで使う
 * (レイヤーの取り違えがピクセル差として現れるようにするため)。
 * 差し込んだ静的状態はテスト終了時に復元する。
 */
public class YukkuriSnapshotPixelTest {

	private static final int CANVAS_W = 1000;
	private static final int CANVAS_H = 800;
	private static final int IMG_W = 46;
	private static final int IMG_H = 34;

	private static Object savedMarisaPack;
	private static Object savedMarisaOffset;
	private static Object savedRemiryaPack;
	private static Object savedRemiryaOffset;
	private static BufferedImage[] savedShadowImages;
	private static int[] savedShadowImgH;

	/** アタッチメント描画確認用のテスト画像。 */
	private static final BufferedImage ATTACH_IMAGE = makePatternImage(999);

	/** テスト用アタッチメント。固定の境界・オフセットとテスト画像を返す。 */
	private static class TestAttachment extends Attachment {
		private static final long serialVersionUID = 1L;

		TestAttachment() {
			super();
			setW(30);
			setH(20);
			setPivotX(15);
			setPivotY(10);
		}

		@Override
		public BufferedImage getImage(Yukkuri body) {
			return ATTACH_IMAGE;
		}

		@Override
		protected TickResult update() {
			return TickResult.NONE;
		}

		@Override
		public void resetBoundary() {
		}

		@Override
		public int getOfsX() {
			return 6;
		}

		@Override
		public int getOfsY() {
			return -4;
		}

		@Override
		public int getParentOrigin() {
			return 0;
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
		savedRemiryaPack = injectPack(Remirya.class);
		savedRemiryaOffset = getStatic(Remirya.class, "directionOffset");
		injectDirectionOffset(Remirya.class);

		savedShadowImages = YukkuriSpriteDelegate.getShadowImages();
		savedShadowImgH = YukkuriSpriteDelegate.getShadowImgH();
		BufferedImage[] shadows = new BufferedImage[3];
		for (int i = 0; i < shadows.length; i++) {
			shadows[i] = makeShadowImage(i);
		}
		YukkuriSpriteDelegate.setShadowImages(shadows);
		YukkuriSpriteDelegate.setShadowImgH(new int[] { 5, 7, 9 });
	}

	@AfterAll
	public static void tearDownClass() throws Exception {
		MyPane.setSelectedYukkuri(null);
		setStatic(Marisa.class, "imagePack", savedMarisaPack);
		setStatic(Marisa.class, "directionOffset", savedMarisaOffset);
		setStatic(Remirya.class, "imagePack", savedRemiryaPack);
		setStatic(Remirya.class, "directionOffset", savedRemiryaOffset);
		YukkuriSpriteDelegate.setShadowImages(savedShadowImages);
		YukkuriSpriteDelegate.setShadowImgH(savedShadowImgH);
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

	/**
	 * 種別クラスの imagePack へテスト画像を差し込み、元の値を返す。
	 * 画像は (ImageCode, 方向, 年齢状態) ごとに模様を変える。
	 */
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

	/** 方向オフセットを「画像も矩形も方向で切り替わる」実環境相当の値にする。 */
	private static void injectDirectionOffset(Class<?> clazz) throws Exception {
		int[][] offset = new int[ImageCode.values().length][2];
		for (int i = 0; i < offset.length; i++) {
			offset[i][0] = 1;
			offset[i][1] = 1;
		}
		setStatic(clazz, "directionOffset", offset);
	}

	/** (種別, 方向, 年齢) で模様が変わる判別用画像。非対称模様で反転・切り出し差も検出する。 */
	private static BufferedImage makePatternImage(int seed) {
		BufferedImage img = new BufferedImage(IMG_W, IMG_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		int r = 40 + (seed * 37) % 200;
		int gg = 40 + (seed * 91) % 200;
		int b = 40 + (seed * 53) % 200;
		g.setColor(new java.awt.Color(r, gg, b, 255));
		g.fillRect(0, 0, IMG_W, IMG_H);
		g.setColor(new java.awt.Color(255 - r, 255 - gg, 255 - b, 255));
		g.drawLine(0, 0, IMG_W - 1, IMG_H - 1);
		g.drawLine(0, IMG_H - 1, IMG_W - 1, 0);
		g.drawRect(0, 0, IMG_W - 1, IMG_H - 1);
		g.fillRect(0, 0, 11, 6);
		g.fillRect(IMG_W - 8, IMG_H - 12, 8, 12);
		g.dispose();
		return img;
	}

	private static BufferedImage makeShadowImage(int ageIndex) {
		BufferedImage img = new BufferedImage(40, 12, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setColor(new java.awt.Color(10, 10, 10, 90 + ageIndex * 40));
		g.fillRect(0, 0, 40, 12);
		g.dispose();
		return img;
	}

	private static void installSprites(Yukkuri body, int baseW, int baseH,
			int expandW, int expandH, int braidW, int braidH) {
		Sprite[] base = new Sprite[3];
		Sprite[] expand = new Sprite[3];
		Sprite[] braid = new Sprite[3];
		for (int i = 0; i < 3; i++) {
			base[i] = new Sprite(baseW, baseH, Sprite.PIVOT_CENTER_BOTTOM);
			expand[i] = new Sprite(expandW, expandH, Sprite.PIVOT_CENTER_BOTTOM);
			braid[i] = new Sprite(braidW, braidH, Sprite.PIVOT_CENTER_BOTTOM);
		}
		body.setSpriteSet(base);
		body.setExpandSpr(expand);
		body.setBraidSpr(braid);
	}

	private static Marisa createMarisa() {
		Marisa body = new Marisa();
		body.setObjId(Numbering.INSTANCE.numberingObjId());
		body.setUniqueId(Numbering.INSTANCE.numberingYukkuriId());
		installSprites(body, 100, 80, 100, 80, 64, 44);
		body.setX(300);
		body.setY(350);
		body.setZ(0);
		body.setAgeState(AgeState.ADULT);
		body.setDirection(Direction.LEFT);
		body.setOkazaris(new Okazari(body, OkazariType.DEFAULT));
		return body;
	}

	private static Remirya createRemirya() {
		Remirya body = new Remirya();
		body.setObjId(Numbering.INSTANCE.numberingObjId());
		body.setUniqueId(Numbering.INSTANCE.numberingYukkuriId());
		installSprites(body, 100, 80, 100, 80, 64, 44);
		body.setX(300);
		body.setY(350);
		body.setZ(0);
		body.setAgeState(AgeState.ADULT);
		body.setDirection(Direction.LEFT);
		return body;
	}

	private static World newWorldWith(Yukkuri... bodies) {
		World world = new World(0, 0);
		GameWorld.set(world);
		for (Yukkuri body : bodies) {
			world.getCurrentWorldState().getYukkuriRegistry()
					.put(Integer.valueOf(body.getUniqueId()), body);
		}
		return world;
	}

	private static Graphics2D newGraphics(BufferedImage canvas) {
		Graphics2D g2 = canvas.createGraphics();
		g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
		g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
				RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		return g2;
	}

	private static void calcBodyRect(Point4y origin, Sprite spr) {
		final int sizeW = Translate.transSize(spr.getImageW());
		final int sizeH = Translate.transSize(spr.getImageH());
		int pivX = Translate.transSize(spr.getPivotX());
		int pivY = Translate.transSize(spr.getPivotY());
		spr.calcScreenRect(origin, pivX, pivY, sizeW, sizeH);
	}

	/**
	 * 従来経路の再現。{@link Renderer} の YUKKURI 節の文をそのまま写し、
	 * 矩形計算は MyPane.calcDrawBodyPosition と同一式 (Sprite.calcScreenRect) で行う。
	 */
	private static void drawLegacyYukkuri(Graphics2D g2, Yukkuri body) {
		final int direction = body.getDirection().ordinal();
		body.updateSpriteSize();
		Sprite bodyBaseSprite = body.getSpriteSetite();
		Sprite bodyExpandedSprite = body.getExpandedSpriteSet();
		Sprite braidSprite = body.getBraidSprite();
		final int shadowHeight = body.getShadowH();
		Point4y point = new Point4y();
		Translate.translate(body.getDrawOfsX(), body.getDrawOfsY(), point);
		calcBodyRect(point, bodyBaseSprite);
		calcBodyRect(point, bodyExpandedSprite);
		calcBodyRect(point, braidSprite);
		boolean drawShadow = true;
		Entity parentObject = body.takeMappedObj(body.getParentLinkId());
		if (parentObject != null && parentObject.getZ() < body.getZ()) {
			drawShadow = false;
		}
		final Rectangle4y dirSr = bodyExpandedSprite.getScreenRect()[direction];
		if (drawShadow && body.isShadowVisible() && !body.isUnBirth() && 0 <= body.getZ()) {
			if (body.getType() == YukkuriType.REMIRYA && body.isImageNagasiMode()) {
				g2.drawImage(body.getShadowImage(), dirSr.getX(),
						dirSr.getY() + dirSr.getHeight() * 11 / 12 - shadowHeight,
						dirSr.getWidth(), shadowHeight, null);
			} else {
				g2.drawImage(body.getShadowImage(), dirSr.getX(),
						dirSr.getY() + dirSr.getHeight() - shadowHeight,
						dirSr.getWidth(), shadowHeight, null);
			}
		}
		int zoffset = Translate.translateZ(body.getZ());
		bodyBaseSprite.getScreenRect()[0].setY(bodyBaseSprite.getScreenRect()[0].getY() - zoffset);
		bodyExpandedSprite.getScreenRect()[0].setY(bodyExpandedSprite.getScreenRect()[0].getY() - zoffset);
		braidSprite.getScreenRect()[0].setY(braidSprite.getScreenRect()[0].getY() - zoffset);
		bodyBaseSprite.getScreenRect()[1].setY(bodyBaseSprite.getScreenRect()[1].getY() - zoffset);
		bodyExpandedSprite.getScreenRect()[1].setY(bodyExpandedSprite.getScreenRect()[1].getY() - zoffset);
		braidSprite.getScreenRect()[1].setY(braidSprite.getScreenRect()[1].getY() - zoffset);
		body.setScreenPivot(point);
		body.setScreenRect(bodyExpandedSprite.getScreenRect()[0]);
		if (body.getBurialState() != BurialState.ALL) {
			YukkuriUtil.drawYukkuri(g2, null, body);
		}
	}

	/** DTO から対象個体のエントリだけを描く (テスト専用コンシューマ)。 */
	private static BufferedImage renderFromSnapshot(FrameSnapshot snapshot, int ownerId) {
		BufferedImage canvas = new BufferedImage(CANVAS_W, CANVAS_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2 = newGraphics(canvas);
		DrawEntryList list = snapshot.getSortedEntries();
		for (int i = 0; i < list.getCount(); i++) {
			if (list.getOwnerId(i) != ownerId) {
				continue;
			}
			BufferedImage img = snapshot.getImages().get(list.getImageIndex(i));
			if (list.getKind(i) == FrameSnapshot.KIND_SHADOW) {
				g2.drawImage(img, list.getX(i), list.getY(i), list.getW(i), list.getH(i), null);
			} else if (list.getKind(i) == FrameSnapshot.KIND_CROP_BLIT) {
				int crop = list.getAux(i);
				g2.drawImage(img, list.getX(i), list.getY(i),
						list.getX(i) + list.getW(i), list.getY(i) + list.getH(i),
						snapshot.getCropValue(crop, 0), snapshot.getCropValue(crop, 1),
						snapshot.getCropValue(crop, 2), snapshot.getCropValue(crop, 3), null);
			}
		}
		g2.dispose();
		return canvas;
	}

	private static FrameSnapshot buildSnapshot(World world) {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		new SnapshotBuilder().buildInto(snapshot, world);
		return snapshot;
	}

	private static void assertPixelEqual(String caseName, BufferedImage legacy, BufferedImage dto) {
		int mismatches = 0;
		int firstX = -1;
		int firstY = -1;
		int drawn = 0;
		for (int y = 0; y < CANVAS_H; y++) {
			for (int x = 0; x < CANVAS_W; x++) {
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
		assertTrue(drawn > 200, caseName + ": 従来経路の描画ピクセルが少なすぎる (" + drawn
				+ ")。検証が空転している可能性がある");
		assertEquals(0, mismatches, caseName + ": ピクセル不一致 " + mismatches
				+ " 件、最初の不一致は (" + firstX + ", " + firstY + ")");
	}

	private static void assertRectEqual(String what, Rectangle4y a, Rectangle4y b) {
		assertEquals(a.getX(), b.getX(), what + " X");
		assertEquals(a.getY(), b.getY(), what + " Y");
		assertEquals(a.getWidth(), b.getWidth(), what + " W");
		assertEquals(a.getHeight(), b.getHeight(), what + " H");
	}

	/** 書き戻し (個体の screenRect と 3 スプライトの screenRect) が両経路で一致すること。 */
	private static void assertWriteBackEqual(Yukkuri legacy, Yukkuri dto) {
		assertRectEqual("screenRect", legacy.getScreenRect(), dto.getScreenRect());
		Sprite[] legacySprites = { legacy.getSpriteSetite(), legacy.getExpandedSpriteSet(),
				legacy.getBraidSprite() };
		Sprite[] dtoSprites = { dto.getSpriteSetite(), dto.getExpandedSpriteSet(), dto.getBraidSprite() };
		String[] names = { "base", "expand", "braid" };
		for (int s = 0; s < legacySprites.length; s++) {
			for (int d = 0; d < 2; d++) {
				assertRectEqual(names[s] + ".screenRect[" + d + "]",
						legacySprites[s].getScreenRect()[d], dtoSprites[s].getScreenRect()[d]);
			}
		}
	}

	/** 同一構成の 2 体 (従来経路用 / DTO 用) でピクセル比較を行う共通手順。 */
	private void runPixelCase(String caseName, Consumer<Marisa> configurer) {
		Marisa legacyBody = createMarisa();
		configurer.accept(legacyBody);
		Marisa dtoBody = createMarisa();
		configurer.accept(dtoBody);
		World world = newWorldWith(dtoBody);

		BufferedImage legacyCanvas = new BufferedImage(CANVAS_W, CANVAS_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2 = newGraphics(legacyCanvas);
		drawLegacyYukkuri(g2, legacyBody);
		g2.dispose();

		BufferedImage dtoCanvas = renderFromSnapshot(buildSnapshot(world), dtoBody.getUniqueId());
		assertPixelEqual(caseName, legacyCanvas, dtoCanvas);
		assertWriteBackEqual(legacyBody, dtoBody);
	}

	@Test
	@DisplayName("ピクセル一致: 成体・左向き・通常 (おさげ/おかざり含む)")
	public void testAdultLeftNormal() {
		runPixelCase("adultLeftNormal", body -> {
		});
	}

	@Test
	@DisplayName("ピクセル一致: 成体・右向き (負幅の反転矩形)")
	public void testAdultRight() {
		runPixelCase("adultRight", body -> body.setDirection(Direction.RIGHT));
	}

	@Test
	@DisplayName("ピクセル一致: 赤ゆ (BABY)")
	public void testBaby() {
		runPixelCase("baby", body -> body.setAgeState(AgeState.BABY));
	}

	@Test
	@DisplayName("ピクセル一致: 子ゆ (CHILD)")
	public void testChild() {
		runPixelCase("child", body -> body.setAgeState(AgeState.CHILD));
	}

	@Test
	@DisplayName("ピクセル一致: 発情ジャンプ (表情オプション 1)")
	public void testExcitingJump() {
		runPixelCase("excitingJump", body -> {
			body.setExciting(true);
			body.setAge(4);
		});
	}

	@Test
	@DisplayName("ピクセル一致: すっきり伸縮 (表情オプション 2)")
	public void testSukkiri() {
		runPixelCase("sukkiri", body -> {
			body.setSukkiri(true);
			body.setAge(8);
		});
	}

	@Test
	@DisplayName("ピクセル一致: のびのび (表情オプション 4)")
	public void testNobinobi() {
		runPixelCase("nobinobi", body -> {
			body.setNobinobi(true);
			body.setAge(8);
		});
	}

	@Test
	@DisplayName("ピクセル一致: ゆんやあーー (表情オプション 5、逆伸縮)")
	public void testYunnyaa() {
		runPixelCase("yunnyaa", body -> {
			body.setYunnyaa(true);
			body.setAge(8);
		});
	}

	@Test
	@DisplayName("ピクセル一致: 正面うんうん (レイヤーオプション 0)")
	public void testShittingFront() {
		runPixelCase("shittingFront", body -> body.setShitting(true));
	}

	@Test
	@DisplayName("ピクセル一致: 正面つぶれ (レイヤーオプション 0)")
	public void testCrushedFront() {
		runPixelCase("crushedFront", body -> body.setCrushed(true));
	}

	@Test
	@DisplayName("ピクセル一致: 切断ダメージマスク")
	public void testDamageCut() {
		runPixelCase("damageCut", body -> body.setCriticalDamege(CriticalDamageType.CUT));
	}

	@Test
	@DisplayName("ピクセル一致: まだら髪 (HAIR1 マスク)")
	public void testHairBrindled() {
		runPixelCase("hairBrindled", body -> body.setHairState(HairState.BRINDLED1));
	}

	@Test
	@DisplayName("ピクセル一致: 禿 (髪マスクなし)")
	public void testHairBald() {
		runPixelCase("hairBald", body -> body.setHairState(HairState.BALDHEAD));
	}

	@Test
	@DisplayName("ピクセル一致: 外圧 + (引っ張り)")
	public void testPressurePositive() {
		runPixelCase("pressurePositive", body -> body.setExternalPressure(12));
	}

	@Test
	@DisplayName("ピクセル一致: 外圧 - (圧縮)")
	public void testPressureNegative() {
		runPixelCase("pressureNegative", body -> body.setExternalPressure(-12));
	}

	@Test
	@DisplayName("ピクセル一致: 高い Z (矩形の Z 補正のみ、切り出しなし)")
	public void testHighZ() {
		runPixelCase("highZ", body -> body.setZ(30));
	}

	@Test
	@DisplayName("ピクセル一致: 負の Z (高さ補正 tz による転送元切り出し)")
	public void testNegativeZ() {
		runPixelCase("negativeZ", body -> body.setZ(-25));
	}

	@Test
	@DisplayName("ピクセル一致: 拡張スプライトが大きい (妊娠相当のオフセット)")
	public void testExpandedSprite() {
		runPixelCase("expandedSprite",
				body -> installSprites(body, 100, 80, 124, 98, 64, 44));
	}

	@Test
	@DisplayName("ピクセル一致: アタッチメント付き")
	public void testAttachment() {
		runPixelCase("attachment", body -> body.getAttach().add(new TestAttachment()));
	}

	@Test
	@DisplayName("ピクセル一致: 全埋没 (影のみ描画され、本体は解決されない)")
	public void testBuriedAll() {
		Marisa legacyBody = createMarisa();
		legacyBody.setBurialState(BurialState.ALL);
		Marisa dtoBody = createMarisa();
		dtoBody.setBurialState(BurialState.ALL);
		World world = newWorldWith(dtoBody);

		BufferedImage legacyCanvas = new BufferedImage(CANVAS_W, CANVAS_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2 = newGraphics(legacyCanvas);
		drawLegacyYukkuri(g2, legacyBody);
		g2.dispose();

		FrameSnapshot snapshot = buildSnapshot(world);
		int ownerEntries = 0;
		DrawEntryList list = snapshot.getSortedEntries();
		for (int i = 0; i < list.getCount(); i++) {
			if (list.getOwnerId(i) == dtoBody.getUniqueId()) {
				ownerEntries++;
				assertEquals(FrameSnapshot.KIND_SHADOW, list.getKind(i),
						"全埋没では影エントリのみが残るはず");
			}
		}
		assertEquals(1, ownerEntries, "全埋没では影エントリ 1 件のみ");
		assertPixelEqual("buriedAll", legacyCanvas, renderFromSnapshot(snapshot, dtoBody.getUniqueId()));
		assertWriteBackEqual(legacyBody, dtoBody);
	}

	@Test
	@DisplayName("ピクセル一致: 親リンク (影抑制 + リンク先の表情による全体補正)")
	public void testParentLinked() {
		Marisa parent = createMarisa();
		parent.setExciting(true);
		parent.setAge(4);
		parent.setZ(0);
		Marisa legacyChild = createMarisa();
		legacyChild.setParentLinkId(parent.getUniqueId());
		legacyChild.setZ(10);
		Marisa dtoChild = createMarisa();
		dtoChild.setParentLinkId(parent.getUniqueId());
		dtoChild.setZ(10);
		World world = newWorldWith(parent, dtoChild);

		BufferedImage legacyCanvas = new BufferedImage(CANVAS_W, CANVAS_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2 = newGraphics(legacyCanvas);
		drawLegacyYukkuri(g2, legacyChild);
		g2.dispose();

		BufferedImage dtoCanvas = renderFromSnapshot(buildSnapshot(world), dtoChild.getUniqueId());
		assertPixelEqual("parentLinked", legacyCanvas, dtoCanvas);
		assertWriteBackEqual(legacyChild, dtoChild);
	}

	@Test
	@DisplayName("ピクセル一致: れみりゃ流しモード (影の特殊位置 11/12)")
	public void testRemiryaNagasiShadow() {
		Remirya legacyBody = createRemirya();
		legacyBody.setImageNagasiMode(true);
		Remirya dtoBody = createRemirya();
		dtoBody.setImageNagasiMode(true);
		World world = newWorldWith(dtoBody);

		BufferedImage legacyCanvas = new BufferedImage(CANVAS_W, CANVAS_H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2 = newGraphics(legacyCanvas);
		drawLegacyYukkuri(g2, legacyBody);
		g2.dispose();

		BufferedImage dtoCanvas = renderFromSnapshot(buildSnapshot(world), dtoBody.getUniqueId());
		assertPixelEqual("remiryaNagasiShadow", legacyCanvas, dtoCanvas);
		assertWriteBackEqual(legacyBody, dtoBody);
	}

	@Test
	@DisplayName("DTO 構造: 通常個体は影エントリ + 切り出し付きレイヤーで構成される")
	public void testEntryStructure() {
		Marisa dtoBody = createMarisa();
		World world = newWorldWith(dtoBody);
		FrameSnapshot snapshot = buildSnapshot(world);
		DrawEntryList list = snapshot.getSortedEntries();
		int shadowCount = 0;
		int cropCount = 0;
		for (int i = 0; i < list.getCount(); i++) {
			if (list.getOwnerId(i) != dtoBody.getUniqueId()) {
				continue;
			}
			if (list.getKind(i) == FrameSnapshot.KIND_SHADOW) {
				shadowCount++;
			} else if (list.getKind(i) == FrameSnapshot.KIND_CROP_BLIT) {
				cropCount++;
			}
		}
		assertEquals(1, shadowCount, "影は 1 件");
		assertTrue(cropCount >= 5, "レイヤーは複数件あるはず (実際: " + cropCount + ")");
		assertEquals(cropCount, snapshot.getCropCount(),
				"切り出し矩形テーブルの件数は切り出し付きエントリと一致する");
	}

	@Test
	@DisplayName("ピン留め個体: 解決済み矩形が DTO のピン留めリストへ取り込まれる")
	public void testPinnedRectCaptured() {
		Marisa dtoBody = createMarisa();
		dtoBody.setPinned(true);
		World world = newWorldWith(dtoBody);
		FrameSnapshot snapshot = buildSnapshot(world);
		assertEquals(1, snapshot.getPinnedCount());
		Rectangle4y rect = dtoBody.getScreenRect();
		assertEquals(rect.getX(), snapshot.getPinnedValue(0, 0));
		assertEquals(rect.getY(), snapshot.getPinnedValue(0, 1));
		assertEquals(rect.getWidth(), snapshot.getPinnedValue(0, 2));
		assertEquals(rect.getHeight(), snapshot.getPinnedValue(0, 3));
	}

	@Test
	@DisplayName("メッセージ: 本文・矩形・文字サイズ・色・ストロークが DTO へ取り込まれる")
	public void testMessageCaptured() {
		Marisa dtoBody = createMarisa();
		BasicStrokeEx stroke = new BasicStrokeEx(2.0f);
		dtoBody.setMessageBuffer("test message");
		dtoBody.setMessageTextSize(12);
		dtoBody.setMessageBoxColor(new Color4y(10, 20, 30, 40));
		dtoBody.setMessageLineColor(new Color4y(50, 60, 70, 80));
		dtoBody.setMessageWindowStroke(stroke);
		World world = newWorldWith(dtoBody);
		FrameSnapshot snapshot = buildSnapshot(world);
		assertEquals(1, snapshot.getMessageCount());
		assertEquals("test message", snapshot.getMessageText(0));
		Rectangle4y rect = dtoBody.getScreenRect();
		assertEquals(rect.getX(), snapshot.getMessageValue(0, FrameSnapshot.MESSAGE_RECT_X));
		assertEquals(rect.getY(), snapshot.getMessageValue(0, FrameSnapshot.MESSAGE_RECT_Y));
		assertEquals(12, snapshot.getMessageValue(0, FrameSnapshot.MESSAGE_FONT_SIZE));
		assertEquals(new java.awt.Color(10, 20, 30, 40).getRGB(),
				snapshot.getMessageValue(0, FrameSnapshot.MESSAGE_BOX_ARGB));
		assertEquals(new java.awt.Color(50, 60, 70, 80).getRGB(),
				snapshot.getMessageValue(0, FrameSnapshot.MESSAGE_LINE_ARGB));
		assertEquals(stroke, snapshot.getMessageStroke(0));
	}

	@Test
	@DisplayName("選択中個体: ヘッダへ ID・矩形・ageMod が設定される")
	public void testSelectedHeader() {
		Marisa dtoBody = createMarisa();
		dtoBody.setAge(6);
		World world = newWorldWith(dtoBody);
		MyPane.setSelectedYukkuri(dtoBody);
		try {
			FrameSnapshot snapshot = buildSnapshot(world);
			assertEquals(dtoBody.getUniqueId(), snapshot.getSelectedId());
			Rectangle4y rect = dtoBody.getScreenRect();
			assertEquals(rect.getX(), snapshot.getSelectedRectValue(0));
			assertEquals(rect.getY(), snapshot.getSelectedRectValue(1));
			assertEquals(rect.getWidth(), snapshot.getSelectedRectValue(2));
			assertEquals(rect.getHeight(), snapshot.getSelectedRectValue(3));
			assertEquals(2, snapshot.getSelectedAgeMod());
		} finally {
			MyPane.setSelectedYukkuri(null);
		}
	}
}
