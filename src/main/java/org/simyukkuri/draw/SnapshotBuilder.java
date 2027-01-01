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
import org.simyukkuri.entity.core.world.WorldEntity;
import org.simyukkuri.entity.core.world.item.BeltconveyorObj;
import org.simyukkuri.entity.core.world.mobile.Shit;
import org.simyukkuri.entity.core.world.mobile.Vomit;
import org.simyukkuri.enums.AgeState;
import org.simyukkuri.field.impl.Barrier;
import org.simyukkuri.field.impl.Beltconveyor;
import org.simyukkuri.field.impl.Farm;
import org.simyukkuri.field.impl.Pool;
import org.simyukkuri.system.WorldState;
import org.simyukkuri.util.GameEnvironment;
import org.simyukkuri.util.GameWorld;
import org.simyukkuri.visual.TerrainBillboard;

/**
 * スナップショット・ビルダー (Phase 2 ロック分離、U1).
 *
 * <p>ゲームスレッドが {@code stepRun()} 直後、{@code SimYukkuri.lock} を
 * 保持したまま実行し、その tick の描画に必要な情報を「解決済み」
 * (レイヤー選択・矩形計算・ソート完了) の値リストとして {@link FrameSnapshot}
 * に詰め、{@link SnapshotExchange} 経由で公開する。EDT 側の消費 (blit のみ) は
 * U3 で実装するため、U1 の間は {@code renderpath = snapshot} 指定時に
 * 構築と公開だけを行い、実際の描画は従来経路 (Renderer) が担う。
 *
 * <p>U1 の対象はゆっくり以外: 地形・ビルボード、フィールド図形、
 * プラットフォーム、物 / うんうん / 吐餡 / エフェクト (前面含む)。
 * ゆっくりの解決は U2 で追加する。矩形計算は {@link MyPane#calcDrawPosition}
 * と同一の計算と書き戻し (setScreenPivot / setScreenRect) を行い、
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
		buildFrontEffects(snapshot, world);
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
					// ゆっくりの解決は U2 で追加する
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
