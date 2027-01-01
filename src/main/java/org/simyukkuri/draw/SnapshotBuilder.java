package org.simyukkuri.draw;

import java.awt.Color;
import java.awt.TexturePaint;
import java.awt.image.BufferedImage;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import org.simyukkuri.engine.World;
import org.simyukkuri.entity.core.Entity;
import org.simyukkuri.entity.core.effect.Effect;
import org.simyukkuri.entity.core.living.yukkuri.Yukkuri;
import org.simyukkuri.entity.core.world.WorldEntity;
import org.simyukkuri.entity.core.world.bodylinked.Stalk;
import org.simyukkuri.entity.core.world.item.BeltconveyorObj;
import org.simyukkuri.entity.core.world.mobile.Shit;
import org.simyukkuri.entity.core.world.mobile.Vomit;
import org.simyukkuri.enums.AgeState;
import org.simyukkuri.enums.BurialState;
import org.simyukkuri.enums.YukkuriType;
import org.simyukkuri.field.impl.Barrier;
import org.simyukkuri.field.impl.Beltconveyor;
import org.simyukkuri.field.impl.Farm;
import org.simyukkuri.field.impl.Pool;
import org.simyukkuri.system.Sprite;
import org.simyukkuri.system.WorldState;
import org.simyukkuri.util.GameEnvironment;
import org.simyukkuri.util.GameWorld;
import org.simyukkuri.util.YukkuriUtil;
import org.simyukkuri.visual.TerrainBillboard;

/**
 * スナップショット・ビルダー (Phase 2 ロック分離、U1).
 *
 * <p>ゲームスレッドが {@code stepRun()} 直後、{@code SimYukkuri.lock} を
 * 保持したまま実行し、その tick の描画に必要な情報を「解決済み」
 * (レイヤー選択・矩形計算・ソート完了) の値リストとして {@link FrameSnapshot}
 * に詰め、{@link SnapshotExchange} 経由で公開する。EDT 側の消費 (blit のみ) は
 * U3 で実装した ({@link SnapshotRenderer})。{@code renderpath = snapshot}
 * 指定時は構築・公開に加えて描画もスナップショット経路で行う
 * (デフォルトは legacy のまま。反転は U6)。
 *
 * <p>対象は全レイヤー: 地形・ビルボード、フィールド図形、
 * プラットフォーム、物 / うんうん / 吐餡 / エフェクト (前面含む) と
 * ゆっくり本体 (U2 で追加)。ゆっくりの解決は {@link Renderer} の
 * YUKKURI 節と {@link YukkuriUtil#drawYukkuri} の解決部をそのまま
 * ビルダー側で実行し、レイヤー描画は切り出し矩形付きエントリ
 * ({@link FrameSnapshot#KIND_CROP_BLIT}) として記録する。
 * 矩形計算は {@link MyPane#calcDrawPosition} / {@code calcDrawBodyPosition}
 * と同一の計算と書き戻し (setScreenPivot / setScreenRect、Sprite の
 * screenRect への Z 補正とジャンプ補正) を行い、
 * sim 側が screenRect を読む意味論を従来と同一に保つ。
 *
 * <p>有効化は ini の {@code renderpath = snapshot} で行い、起動時に
 * {@link #setEnabled(boolean)} を呼ぶ。デフォルトは無効 (従来経路のみ)。
 */
public final class SnapshotBuilder {

	private static volatile boolean enabled;

	private final Point4y tmpPoint = new Point4y();
	private final Rectangle4y tmpRect = new Rectangle4y();
	private final BufferedImage[] layerTmp = new BufferedImage[10];
	private final int[] polygonX = new int[4];
	private final int[] polygonY = new int[4];
	private final List<Object> queue = new LinkedList<Object>();
	private final YukkuriEntrySink yukkuriSink = new YukkuriEntrySink();

	/**
	 * ビルダーの有効・無効を切り替える。
	 *
	 * @param value true で有効
	 */
	public static void setEnabled(boolean value) {
		enabled = value;
	}

	/**
	 * ビルダーが有効かどうか。
	 *
	 * @return 有効なら true
	 */
	public static boolean isEnabled() {
		return enabled;
	}

	/**
	 * 現在のワールド状態からスナップショットを構築し、交換器へ公開する。
	 *
	 * @param exchange 公開先の交換器
	 * @return 構築して公開したら true。使用中バッファのため見送った場合や
	 *         ワールドが未初期化の場合は false
	 */
	public boolean build(SnapshotExchange exchange) {
		World world = GameWorld.get();
		if (world == null) {
			return false;
		}
		FrameSnapshot snapshot = exchange.acquireWriteBuffer();
		if (snapshot == null) {
			return false;
		}
		buildInto(snapshot, world);
		exchange.publish(snapshot);
		return true;
	}

	/**
	 * 指定ワールドの現在状態をスナップショットへ構築する (本体。単体テスト用に分離)。
	 *
	 * @param snapshot 構築先 (初期化済み)
	 * @param world 対象ワールド
	 */
	void buildInto(FrameSnapshot snapshot, World world) {
		final WorldState map = world.getCurrentWorldState();

		snapshot.setDayState(GameEnvironment.getDayState().ordinal());
		snapshot.setBackground(TerrainField.getBackgroundImage(), TerrainField.getBackgroundTransform());
		snapshot.setHoldItem(world.getPlayer() != null && world.getPlayer().getHoldItem() != null);

		buildBillboardList(snapshot.getFloorBillboards(), snapshot, TerrainField.getFloorList());
		buildBillboardList(snapshot.getCeilingBillboards(), snapshot, TerrainField.getCeilingList());
		buildFieldShapes(snapshot, map);
		buildPlatforms(snapshot, world);
		buildSortedEntries(snapshot, world);
		buildHitEntries(snapshot, world);
		buildFrontEffects(snapshot, world);
	}

	private void buildHitEntries(FrameSnapshot snapshot, World world) {
		queue.clear();
		queue.addAll(world.getWorldEntities());
		queue.addAll(world.getFixedObjects());
		queue.addAll(world.getObjects());
		queue.addAll(world.getPlatforms());
		Collections.sort(queue, RenderOrderComparator.getInstance());
		for (int i = queue.size() - 1; i >= 0; i--) {
			Entity source = (Entity) queue.get(i);
			addHitEntry(snapshot.getHitEntries(), source, world, false);
		}
		for (WorldEntity platform : world.getPlatforms()) {
			addHitEntry(snapshot.getPlatformHitEntries(), platform, world, true);
		}
	}

	private void addHitEntry(FrameSnapshot.HitEntryList list, Entity source, World world,
			boolean forceBoundary) {
		Entity normal = resolveHitTarget(source, world, false);
		Entity stalk = resolveHitTarget(source, world, true);
		final Rectangle4y normalRect = normal.getScreenRect();
		final Rectangle4y stalkRect = stalk.getScreenRect();
		int[] entry = new int[FrameSnapshot.HIT_STRIDE];
		entry[FrameSnapshot.HIT_SOURCE] = source.getObjId();
		entry[FrameSnapshot.HIT_RELATION] = hitRelation(source, normal, stalk);
		entry[FrameSnapshot.HIT_CAN_GRAB] = source.isCanGrab() ? 1 : 0;
		entry[FrameSnapshot.HIT_KIND] = forceBoundary && source instanceof BeltconveyorObj
				? FrameSnapshot.HIT_KIND_POLYGON : 0;
		writeHitMode(entry, FrameSnapshot.HIT_NORMAL, normal, normalRect, forceBoundary);
		writeHitMode(entry, FrameSnapshot.HIT_STALK, stalk, stalkRect, forceBoundary);
		if (source instanceof BeltconveyorObj) {
			BeltconveyorObj belt = (BeltconveyorObj) source;
			belt.getImageLayer(layerTmp);
			belt.resolveDrawPaint(layerTmp, polygonX, polygonY);
			for (int point = 0; point < 4; point++) {
				entry[FrameSnapshot.HIT_POLYGON + point * 2] = polygonX[point];
				entry[FrameSnapshot.HIT_POLYGON + point * 2 + 1] = polygonY[point];
			}
		}
		list.add(entry);
	}

	private Entity resolveHitTarget(Entity source, World world, boolean stalkMode) {
		if (stalkMode && source instanceof Yukkuri) {
			Yukkuri body = (Yukkuri) source;
			if (body.getStalks() != null && !body.getStalks().isEmpty()) {
				return body.getStalks().get(0);
			}
		} else if (!stalkMode && source instanceof Stalk) {
			Yukkuri body = world.getCurrentWorldState().getYukkuriRegistry()
					.get(((Stalk) source).getPlantYukkuri());
			if (body != null) {
				return body;
			}
		}
		return source;
	}

	private int hitRelation(Entity source, Entity normal, Entity stalk) {
		if (source instanceof Stalk && normal != source) {
			return normal.getObjId();
		}
		if (source instanceof Yukkuri && stalk != source) {
			return stalk.getObjId();
		}
		return -1;
	}

	private void writeHitMode(int[] entry, int base, Entity target, Rectangle4y rect,
			boolean forceBoundary) {
		Rectangle4y shape = new Rectangle4y();
		if (!forceBoundary && target instanceof Yukkuri) {
			((Yukkuri) target).getExpandShape(shape);
		} else {
			target.getBoundaryShape(shape);
		}
		entry[base + FrameSnapshot.HIT_TARGET] = target.getObjId();
		entry[base + FrameSnapshot.HIT_X] = rect.getX();
		entry[base + FrameSnapshot.HIT_Y] = rect.getY();
		entry[base + FrameSnapshot.HIT_W] = rect.getWidth();
		entry[base + FrameSnapshot.HIT_H] = rect.getHeight();
		entry[base + FrameSnapshot.HIT_ORIGIN_X] = rect.getX() + Translate.transSize(shape.getX());
		entry[base + FrameSnapshot.HIT_ORIGIN_Y] = rect.getY() + Translate.transSize(shape.getY());
	}

	private void buildBillboardList(FrameSnapshot.DrawEntryList list, FrameSnapshot snapshot,
			List<TerrainBillboard> billboards) {
		if (billboards == null) {
			return;
		}
		for (TerrainBillboard billboard : billboards) {
			int imageIndex = snapshot.internImage(billboard.getImage());
			int transformIndex = snapshot.addTransform(billboard.getXform());
			list.add(imageIndex, 0, 0, 0, 0, FrameSnapshot.KIND_BILLBOARD, 0, transformIndex);
		}
	}

	private void buildFieldShapes(FrameSnapshot snapshot, WorldState map) {
		List<Farm> farms = map.getFarms();
		for (int i = farms.size() - 1; i >= 0; i--) {
			Farm farm = farms.get(i);
			Translate.getPolygonPoint(farm.getFieldSx(), farm.getFieldSy(), farm.getFieldEx(),
					farm.getFieldEy(), polygonX, polygonY);
			int paintIndex = snapshot.addPaint(Farm.getTexture());
			snapshot.addFieldShape(FrameSnapshot.SHAPE_FILL_PAINT, polygonX, polygonY, paintIndex, 0);
		}
		List<Pool> pools = map.getPools();
		for (int i = pools.size() - 1; i >= 0; i--) {
			Pool pool = pools.get(i);
			Translate.getPolygonPoint(pool.getFieldSx(), pool.getFieldSy(), pool.getFieldEx(),
					pool.getFieldEy(), polygonX, polygonY);
			int rockIndex = snapshot.addPaint(Pool.ROCK_COLOR);
			snapshot.addFieldShape(FrameSnapshot.SHAPE_FILL_PAINT, polygonX, polygonY, rockIndex, 0);
			Translate.getPolygonPoint(pool.getFieldSx() + 8, pool.getFieldSy() + 8,
					pool.getFieldEx() - 8, pool.getFieldEy() - 8, polygonX, polygonY);
			int waterIndex = snapshot.addPaint(Pool.getTexture());
			snapshot.addFieldShape(FrameSnapshot.SHAPE_FILL_PAINT, polygonX, polygonY, waterIndex, 0);
		}
		List<Beltconveyor> beltconveyors = map.getBeltconveyors();
		for (int i = beltconveyors.size() - 1; i >= 0; i--) {
			Beltconveyor beltconveyor = beltconveyors.get(i);
			Translate.getPolygonPoint(beltconveyor.getFieldSx(), beltconveyor.getFieldSy(),
					beltconveyor.getFieldEx(), beltconveyor.getFieldEy(), polygonX, polygonY);
			int paintIndex = snapshot.addPaint(beltconveyor.getDrawTexture());
			snapshot.addFieldShape(FrameSnapshot.SHAPE_FILL_PAINT, polygonX, polygonY, paintIndex, 0);
		}
		for (Barrier barrier : map.getBarriers()) {
			Color4y color = barrier.getColor();
			int argb = new Color(color.getRed(), color.getGreen(), color.getBlue()).getRGB();
			snapshot.addBarrier(barrier.getFieldSx(), barrier.getFieldSy(), barrier.getFieldEx(),
					barrier.getFieldEy(), argb);
		}
	}

	private void buildPlatforms(FrameSnapshot snapshot, World world) {
		FrameSnapshot.DrawEntryList list = snapshot.getPlatforms();
		for (WorldEntity platform : world.getPlatforms()) {
			calcDrawRect(platform);
			if (platform instanceof BeltconveyorObj) {
				BeltconveyorObj belt = (BeltconveyorObj) platform;
				belt.getImageLayer(layerTmp);
				TexturePaint paint = belt.resolveDrawPaint(layerTmp, polygonX, polygonY);
				int paintIndex = snapshot.addPaint(paint);
				int polygonIndex = snapshot.addPolygon(polygonX, polygonY, paintIndex);
				list.add(-1, 0, 0, 0, 0, FrameSnapshot.KIND_POLYGON, platform.getObjId(), polygonIndex);
			} else {
				int layerCount = platform.getImageLayer(layerTmp);
				for (int j = 0; j < layerCount; j++) {
					int imageIndex = snapshot.internImage(layerTmp[j]);
					list.add(imageIndex, tmpRect.getX(), tmpRect.getY(), tmpRect.getWidth(),
							tmpRect.getHeight(), FrameSnapshot.KIND_BLIT, platform.getObjId(), 0);
				}
			}
		}
	}

	private void buildSortedEntries(FrameSnapshot snapshot, World world) {
		queue.clear();
		queue.addAll(world.getWorldEntities());
		queue.addAll(world.getFixedObjects());
		queue.addAll(world.getObjects());
		queue.addAll(world.getSortedEffects());
		List<TerrainBillboard> billboards = TerrainField.getBillboards();
		if (billboards != null) {
			queue.addAll(billboards);
		}
		Collections.sort(queue, RenderOrderComparator.getInstance());

		FrameSnapshot.DrawEntryList list = snapshot.getSortedEntries();
		for (Object o : queue) {
			if (o instanceof TerrainBillboard) {
				TerrainBillboard billboard = (TerrainBillboard) o;
				int imageIndex = snapshot.internImage(billboard.getImage());
				int transformIndex = snapshot.addTransform(billboard.getXform());
				list.add(imageIndex, 0, 0, 0, 0, FrameSnapshot.KIND_BILLBOARD, 0, transformIndex);
				continue;
			}
			Entity entity = (Entity) o;
			switch (entity.getObjType()) {
				case YUKKURI:
					buildYukkuri(list, snapshot, (Yukkuri) entity);
					break;
				case SHIT:
					buildShit(list, snapshot, (Shit) entity);
					break;
				case VOMIT:
					buildVomit(list, snapshot, (Vomit) entity);
					break;
				case FIX_OBJECT:
					buildObjectLayers(list, snapshot, (WorldEntity) entity, false);
					break;
				case OBJECT:
					buildObjectLayers(list, snapshot, (WorldEntity) entity, true);
					break;
				case LIGHT_EFFECT:
					buildEffect(list, snapshot, (Effect) entity);
					break;
				default:
					break;
			}
		}
	}

	/**
	 * ゆっくり 1 体の解決を行う。{@link Renderer} の YUKKURI 節と同一の
	 * 順序・計算・書き戻し (スプライト矩形の Z 補正、setScreenPivot /
	 * setScreenRect) を行い、影は通常エントリ、レイヤー群は
	 * {@link YukkuriUtil#drawYukkuri} の解決部をシンク経由で実行して
	 * 切り出し付きエントリとして記録する。
	 *
	 * @param list 出力先の描画リスト (ソート済み)
	 * @param snapshot 構築中のスナップショット
	 * @param body 対象のゆっくり
	 */
	private void buildYukkuri(FrameSnapshot.DrawEntryList list, FrameSnapshot snapshot, Yukkuri body) {
		final int direction = body.getDirection().ordinal();
		body.updateSpriteSize();
		Sprite bodyBaseSprite = body.getSpriteSetite();
		Sprite bodyExpandedSprite = body.getExpandedSpriteSet();
		final int shadowHeight = body.getShadowH();
		Translate.translate(body.getDrawOfsX(), body.getDrawOfsY(), tmpPoint);
		calcDrawBodyRect(tmpPoint, bodyBaseSprite);
		calcDrawBodyRect(tmpPoint, bodyExpandedSprite);
		Sprite braidSprite = body.getBraidSprite();
		calcDrawBodyRect(tmpPoint, braidSprite);
		boolean drawShadow = true;
		Entity parentObject = body.takeMappedObj(body.getParentLinkId());
		if (parentObject != null && parentObject.getZ() < body.getZ()) {
			drawShadow = false;
		}
		final Rectangle4y dirSr = bodyExpandedSprite.getScreenRect()[direction];
		if (drawShadow && body.isShadowVisible() && !body.isUnBirth() && 0 <= body.getZ()) {
			int shadowIndex = snapshot.internImage(body.getShadowImage());
			if (body.getType() == YukkuriType.REMIRYA && body.isImageNagasiMode()) {
				list.add(shadowIndex, dirSr.getX(),
						dirSr.getY() + dirSr.getHeight() * 11 / 12 - shadowHeight,
						dirSr.getWidth(), shadowHeight, FrameSnapshot.KIND_SHADOW,
						body.getUniqueId(), 0);
			} else {
				list.add(shadowIndex, dirSr.getX(), dirSr.getY() + dirSr.getHeight() - shadowHeight,
						dirSr.getWidth(), shadowHeight, FrameSnapshot.KIND_SHADOW,
						body.getUniqueId(), 0);
			}
		}
		int zoffset = Translate.translateZ(body.getZ());
		bodyBaseSprite.getScreenRect()[0].setY(bodyBaseSprite.getScreenRect()[0].getY() - zoffset);
		bodyExpandedSprite.getScreenRect()[0].setY(bodyExpandedSprite.getScreenRect()[0].getY() - zoffset);
		braidSprite.getScreenRect()[0].setY(braidSprite.getScreenRect()[0].getY() - zoffset);
		bodyBaseSprite.getScreenRect()[1].setY(bodyBaseSprite.getScreenRect()[1].getY() - zoffset);
		bodyExpandedSprite.getScreenRect()[1].setY(bodyExpandedSprite.getScreenRect()[1].getY() - zoffset);
		braidSprite.getScreenRect()[1].setY(braidSprite.getScreenRect()[1].getY() - zoffset);
		body.setScreenPivot(tmpPoint);
		body.setScreenRect(bodyExpandedSprite.getScreenRect()[0]);
		if (body.isPinned()) {
			Rectangle4y pinnedRect = bodyExpandedSprite.getScreenRect()[0];
			snapshot.addPinnedRect(pinnedRect.getX(), pinnedRect.getY(), pinnedRect.getWidth(),
					pinnedRect.getHeight());
		}
		if (body.getBurialState() != BurialState.ALL) {
			yukkuriSink.begin(snapshot, list, body.getUniqueId());
			YukkuriUtil.drawYukkuri(body, yukkuriSink);
		}
		if (body.getMessageBuffer() != null && !MyPane.isDisableScript()) {
			Rectangle4y rect = body.getScreenRect();
			snapshot.addMessage(body.getMessageBuffer(), rect.getX(), rect.getY(),
					body.getMessageTextSize(), toArgb(body.getMessageBoxColor()),
					toArgb(body.getMessageLineColor()), body.getMessageWindowStroke());
		}
		if (body == MyPane.getSelectedYukkuri()) {
			Rectangle4y rect = body.getScreenRect();
			snapshot.setSelected(body.getUniqueId(), rect.getX(), rect.getY(), rect.getWidth(),
					rect.getHeight(), (int) (body.getAge() % 4));
		}
	}

	private void buildFrontEffects(FrameSnapshot snapshot, World world) {
		FrameSnapshot.DrawEntryList list = snapshot.getFrontEffects();
		for (Effect effect : world.getFrontEffects()) {
			buildEffect(list, snapshot, effect);
		}
	}

	private void buildShit(FrameSnapshot.DrawEntryList list, FrameSnapshot snapshot, Shit shit) {
		calcDrawRect(shit);
		if (MyPane.getDrawShadowShitBaby() == 1 || shit.getAgeState() != AgeState.BABY || 0 < shit.getZ()) {
			int shadowIndex = snapshot.internImage(shit.getShadowImage());
			list.add(shadowIndex, tmpRect.getX(), tmpRect.getY(), tmpRect.getWidth(),
					tmpRect.getHeight(), FrameSnapshot.KIND_SHADOW, shit.getObjId(), 0);
		}
		int imageIndex = snapshot.internImage(shit.getImage());
		int y = tmpRect.getY() - Translate.translateZ(shit.getZ());
		list.add(imageIndex, tmpRect.getX(), y, tmpRect.getWidth(), tmpRect.getHeight(),
				FrameSnapshot.KIND_BLIT, shit.getObjId(), 0);
	}

	private void buildVomit(FrameSnapshot.DrawEntryList list, FrameSnapshot snapshot, Vomit vomit) {
		calcDrawRect(vomit);
		if (MyPane.getDrawShadowVomitBaby() == 1 || vomit.getAgeState() != AgeState.BABY
				|| 0 < vomit.getZ()) {
			int shadowIndex = snapshot.internImage(vomit.getShadowImage());
			list.add(shadowIndex, tmpRect.getX(), tmpRect.getY(), tmpRect.getWidth(),
					tmpRect.getHeight(), FrameSnapshot.KIND_SHADOW, vomit.getObjId(), 0);
		}
		int imageIndex = snapshot.internImage(vomit.getImage());
		int y = tmpRect.getY() - Translate.translateZ(vomit.getZ());
		list.add(imageIndex, tmpRect.getX(), y, tmpRect.getWidth(), tmpRect.getHeight(),
				FrameSnapshot.KIND_BLIT, vomit.getObjId(), 0);
	}

	private void buildObjectLayers(FrameSnapshot.DrawEntryList list, FrameSnapshot snapshot,
			WorldEntity entity, boolean withShadowAndZ) {
		calcDrawRect(entity);
		if (withShadowAndZ) {
			int shadowIndex = snapshot.internImage(entity.getShadowImage());
			list.add(shadowIndex, tmpRect.getX(), tmpRect.getY(), tmpRect.getWidth(),
					tmpRect.getHeight(), FrameSnapshot.KIND_SHADOW, entity.getObjId(), 0);
			tmpRect.setY(tmpRect.getY() - Translate.translateZ(entity.getZ()));
		}
		int layerCount = entity.getImageLayer(layerTmp);
		for (int i = 0; i < layerCount; i++) {
			int imageIndex = snapshot.internImage(layerTmp[i]);
			list.add(imageIndex, tmpRect.getX(), tmpRect.getY(), tmpRect.getWidth(),
					tmpRect.getHeight(), FrameSnapshot.KIND_BLIT, entity.getObjId(), 0);
		}
	}

	private void buildEffect(FrameSnapshot.DrawEntryList list, FrameSnapshot snapshot, Effect effect) {
		calcDrawRect(effect);
		int imageIndex = snapshot.internImage(effect.getImage());
		int y = tmpRect.getY() - Translate.translateZ(effect.getZ());
		list.add(imageIndex, tmpRect.getX(), y, tmpRect.getWidth(), tmpRect.getHeight(),
				FrameSnapshot.KIND_BLIT, effect.getObjId(), 0);
	}

	/**
	 * MyPane.calcDrawBodyPosition と同一の矩形計算を行う (Sprite の
	 * screenRect へ左右両向き分を書き込む)。
	 *
	 * @param origin 対象ゆっくりの原点 (スクリーン座標)
	 * @param spr 対象スプライト
	 */
	private void calcDrawBodyRect(Point4y origin, Sprite spr) {
		final int sizeW = Translate.transSize(spr.getImageW());
		final int sizeH = Translate.transSize(spr.getImageH());
		int pivX = Translate.transSize(spr.getPivotX());
		int pivY = Translate.transSize(spr.getPivotY());
		spr.calcScreenRect(origin, pivX, pivY, sizeW, sizeH);
	}

	/**
	 * メッセージ色を ARGB 値へ変換する。従来経路は色が未設定だと描画時に
	 * 落ちるため、未設定 (null) は 0 (透明) として扱い、落とさない側に倒す。
	 *
	 * @param color 変換元の色 (null 可)
	 * @return ARGB 値。null の場合は 0
	 */
	private static int toArgb(Color4y color) {
		if (color == null) {
			return 0;
		}
		return new Color(color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha())
				.getRGB();
	}

	/**
	 * ゆっくりのレイヤー描画を DTO エントリへ変換する受け口。
	 * 1 体の解決ごとに begin で出力先を差し替えて使い回す (ゲームスレッド専用)。
	 */
	private static final class YukkuriEntrySink implements YukkuriUtil.LayerDrawSink {
		private FrameSnapshot snapshot;
		private FrameSnapshot.DrawEntryList list;
		private int ownerId;

		void begin(FrameSnapshot targetSnapshot, FrameSnapshot.DrawEntryList targetList,
				int targetOwnerId) {
			snapshot = targetSnapshot;
			list = targetList;
			ownerId = targetOwnerId;
		}

		@Override
		public void drawImage(BufferedImage img, int dx1, int dy1, int dx2, int dy2,
				int sx1, int sy1, int sx2, int sy2) {
			int imageIndex = snapshot.internImage(img);
			int cropIndex = snapshot.addCropRect(sx1, sy1, sx2, sy2);
			list.add(imageIndex, dx1, dy1, dx2 - dx1, dy2 - dy1, FrameSnapshot.KIND_CROP_BLIT,
					ownerId, cropIndex);
		}
	}

	/**
	 * MyPane.calcDrawPosition と同一の矩形計算と書き戻しを行う。
	 *
	 * @param entity 対象エンティティ (結果は tmpRect に入る)
	 */
	private void calcDrawRect(Entity entity) {
		final int sizeW = Translate.transSize(entity.getW());
		final int sizeH = Translate.transSize(entity.getH());
		int pivX = Translate.transSize(entity.getPivotX());
		int pivY = Translate.transSize(entity.getPivotY());
		Translate.translate(entity.getX(), entity.getY(), tmpPoint);
		tmpRect.setX(tmpPoint.getX() - pivX);
		tmpRect.setY(tmpPoint.getY() - pivY);
		tmpRect.setWidth(sizeW);
		tmpRect.setHeight(sizeH);
		entity.setScreenPivot(tmpPoint);
		entity.setScreenRect(tmpRect);
	}
}
