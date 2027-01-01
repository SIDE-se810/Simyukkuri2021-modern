package org.simyukkuri.draw;

import java.awt.Paint;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 1 フレーム分の「解決済み描画リスト」DTO (Phase 2 ロック分離).
 *
 * <p>ゲームスレッドのスナップショット・ビルダーが、レイヤー選択・矩形計算・
 * ソートまで終えた結果を値だけの形で詰める。含まれるのはプリミティブ (int) と
 * 不変参照 ({@link BufferedImage}、テクスチャ {@link Paint}、変換のコピー) のみで、
 * 可変オブジェクト (Entity / Yukkuri / Sprite / WorldState) への参照は一切含めない。
 * EDT 側はこの DTO をロックなしで読み、画像の blit だけを行う (消費側は {@link SnapshotRenderer}、U3 で実装)。
 *
 * <p>バッファは {@link SnapshotExchange} が 2 面を使い回す。再利用のため
 * {@link #reset(long, int)} で件数とテーブルを初期化し、配列容量は保持する。
 * 書き手はゲームスレッドのみ、読み手は EDT のみという所有権移転モデル
 * (設計ドキュメント §5) に従うため、このクラス自体はスレッドセーフではない。
 */
public final class FrameSnapshot {

	/** 描画エントリ種別: 通常の画像 blit */
	public static final int KIND_BLIT = 0;
	/** 描画エントリ種別: 影画像の blit */
	public static final int KIND_SHADOW = 1;
	/** 描画エントリ種別: ビルボード (変換テーブル参照で描く) */
	public static final int KIND_BILLBOARD = 2;
	/** 描画エントリ種別: ポリゴン塗り (ポリゴンテーブル参照) */
	public static final int KIND_POLYGON = 3;
	/** 描画エントリ種別: 切り出し付き blit (切り出し矩形テーブル参照。ゆっくりのレイヤー描画用) */
	public static final int KIND_CROP_BLIT = 4;

	/** フィールド図形種別: ペイント (テクスチャまたは色) でポリゴンを塗る */
	public static final int SHAPE_FILL_PAINT = 0;
	/** フィールド図形種別: 色で直線を引く (バリア) */
	public static final int SHAPE_LINE_COLOR = 1;

	/** 描画エントリの int ストライド */
	static final int ENTRY_STRIDE = 8;
	/** 描画エントリ内の画像テーブル索引の位置 */
	static final int ENTRY_IMAGE = 0;
	/** 描画エントリ内の描画矩形 X の位置 */
	static final int ENTRY_X = 1;
	/** 描画エントリ内の描画矩形 Y の位置 */
	static final int ENTRY_Y = 2;
	/** 描画エントリ内の描画矩形幅の位置 */
	static final int ENTRY_W = 3;
	/** 描画エントリ内の描画矩形高さの位置 */
	static final int ENTRY_H = 4;
	/** 描画エントリ内の種別の位置 */
	static final int ENTRY_KIND = 5;
	/** 描画エントリ内の所有個体 ID の位置 */
	static final int ENTRY_OWNER = 6;
	/** 描画エントリ内の補助索引 (変換 / ポリゴン) の位置 */
	static final int ENTRY_AUX = 7;

	/** フィールド図形エントリの int ストライド (種別 + 4 点 xy + ペイント索引 + 色) */
	static final int SHAPE_STRIDE = 11;

	/** 切り出し矩形エントリの int ストライド (sx1 + sy1 + sx2 + sy2) */
	static final int CROP_STRIDE = 4;

	/** ピン留め矩形エントリの int ストライド (x + y + w + h) */
	static final int PINNED_STRIDE = 4;

	/** メッセージエントリの int ストライド (矩形 x + y、文字サイズ、枠色、線色) */
	static final int MESSAGE_STRIDE = 5;
	/** ヒット判定エントリのストライド (共通 4 + 2 モード各 7 + polygon 8) */
	public static final int HIT_STRIDE = 26;
	/** ポリゴンによるヒット判定を表すエントリ種別 */
	public static final int HIT_KIND_POLYGON = 1;
	/** ソース ID、関係先 ID、canGrab、種別の各フィールド位置 */
	public static final int HIT_SOURCE = 0;
	public static final int HIT_RELATION = 1;
	public static final int HIT_CAN_GRAB = 2;
	public static final int HIT_KIND = 3;
	/** 通常 / stalk モードの各 7 フィールドの開始位置 */
	public static final int HIT_NORMAL = 4;
	public static final int HIT_STALK = 11;
	/** モード内のターゲット、矩形 x/y/w/h、掴み原点 x/y の相対位置 */
	public static final int HIT_TARGET = 0;
	public static final int HIT_X = 1;
	public static final int HIT_Y = 2;
	public static final int HIT_W = 3;
	public static final int HIT_H = 4;
	public static final int HIT_ORIGIN_X = 5;
	public static final int HIT_ORIGIN_Y = 6;
	/** 画面座標ポリゴン 4 点の開始位置 */
	public static final int HIT_POLYGON = 18;
	/** メッセージエントリ内の矩形 X の位置 */
	static final int MESSAGE_RECT_X = 0;
	/** メッセージエントリ内の矩形 Y の位置 */
	static final int MESSAGE_RECT_Y = 1;
	/** メッセージエントリ内の文字サイズの位置 */
	static final int MESSAGE_FONT_SIZE = 2;
	/** メッセージエントリ内の枠色 (ARGB) の位置 */
	static final int MESSAGE_BOX_ARGB = 3;
	/** メッセージエントリ内の線色 (ARGB) の位置 */
	static final int MESSAGE_LINE_ARGB = 4;

	private long seq;
	private int worldGeneration;
	private int dayState;
	private BufferedImage backgroundImage;
	private AffineTransform backgroundTransform;
	private boolean holdItem;
	private int selectedId = -1;
	private final int[] selectedRect = new int[4];
	private int selectedAgeMod;

	private final List<BufferedImage> images = new ArrayList<BufferedImage>();
	private final Map<BufferedImage, Integer> imageIndex = new IdentityHashMap<BufferedImage, Integer>();
	private final List<AffineTransform> transforms = new ArrayList<AffineTransform>();
	private final List<Paint> paints = new ArrayList<Paint>();

	private final DrawEntryList floorBillboards = new DrawEntryList();
	private final DrawEntryList ceilingBillboards = new DrawEntryList();
	private final DrawEntryList platforms = new DrawEntryList();
	private final DrawEntryList sortedEntries = new DrawEntryList();
	private final DrawEntryList frontEffects = new DrawEntryList();

	private int[] polygonData = new int[8 * 16];
	private int[] polygonPaints = new int[16];
	private int polygonCount;

	private int[] cropData = new int[CROP_STRIDE * 64];
	private int cropCount;

	private int[] fieldShapeData = new int[SHAPE_STRIDE * 16];
	private int fieldShapeCount;
	private int[] barrierData = new int[SHAPE_STRIDE * 16];
	private int barrierCount;

	private int[] pinnedData = new int[PINNED_STRIDE * 16];
	private int pinnedCount;

	private final List<String> messageTexts = new ArrayList<String>();
	private final List<Stroke> messageStrokes = new ArrayList<Stroke>();
	private int[] messageData = new int[MESSAGE_STRIDE * 16];
	private int messageCount;
	private final HitEntryList hitEntries = new HitEntryList();
	private final HitEntryList platformHitEntries = new HitEntryList();

	/**
	 * フレームの内容を初期化する。配列容量は保持したまま件数とテーブルを空にする。
	 *
	 * @param newSeq スナップショット連番
	 * @param newWorldGeneration 構築時点の世界世代
	 */
	void reset(long newSeq, int newWorldGeneration) {
		seq = newSeq;
		worldGeneration = newWorldGeneration;
		dayState = 0;
		backgroundImage = null;
		backgroundTransform = null;
		holdItem = false;
		selectedId = -1;
		Arrays.fill(selectedRect, 0);
		selectedAgeMod = 0;
		images.clear();
		imageIndex.clear();
		transforms.clear();
		paints.clear();
		floorBillboards.clear();
		ceilingBillboards.clear();
		platforms.clear();
		sortedEntries.clear();
		frontEffects.clear();
		polygonCount = 0;
		cropCount = 0;
		fieldShapeCount = 0;
		barrierCount = 0;
		pinnedCount = 0;
		messageTexts.clear();
		messageStrokes.clear();
		messageCount = 0;
		hitEntries.clear();
		platformHitEntries.clear();
	}

	/**
	 * 画像をテーブルへ登録し、索引を返す。同一インスタンスは同じ索引に寄せる
	 * (画像は共有プール由来で不変のため)。null は -1 (画像なし) として扱う。
	 *
	 * @param image 登録する画像 (null 可)
	 * @return 画像テーブルへの索引。null の場合は -1
	 */
	public int internImage(BufferedImage image) {
		if (image == null) {
			return -1;
		}
		Integer existing = imageIndex.get(image);
		if (existing != null) {
			return existing.intValue();
		}
		int index = images.size();
		images.add(image);
		imageIndex.put(image, Integer.valueOf(index));
		return index;
	}

	/**
	 * 変換を値コピーしてテーブルへ登録し、索引を返す。
	 *
	 * @param transform コピー元の変換 (null 可)
	 * @return 変換テーブルへの索引。null の場合は -1
	 */
	public int addTransform(AffineTransform transform) {
		if (transform == null) {
			return -1;
		}
		int index = transforms.size();
		transforms.add(new AffineTransform(transform));
		return index;
	}

	/**
	 * ペイント (テクスチャ / 色) をテーブルへ登録し、索引を返す。
	 * ペイントは共有インスタンスで描画中は不変のため、参照のまま保持する。
	 *
	 * @param paint 登録するペイント (null 可)
	 * @return ペイントテーブルへの索引。null の場合は -1
	 */
	public int addPaint(Paint paint) {
		if (paint == null) {
			return -1;
		}
		int index = paints.size();
		paints.add(paint);
		return index;
	}

	/**
	 * ポリゴン (4 点) をテーブルへ登録し、索引を返す。
	 *
	 * @param polygonX 4 点の X 座標 (先頭 4 要素を使う)
	 * @param polygonY 4 点の Y 座標 (先頭 4 要素を使う)
	 * @param paintIndex 塗りに使うペイントの索引 (-1 でなし)
	 * @return ポリゴンテーブルへの索引
	 */
	public int addPolygon(int[] polygonX, int[] polygonY, int paintIndex) {
		if (polygonCount == polygonPaints.length) {
			int newCapacity = polygonPaints.length * 2;
			polygonData = Arrays.copyOf(polygonData, 8 * newCapacity);
			polygonPaints = Arrays.copyOf(polygonPaints, newCapacity);
		}
		int index = polygonCount;
		int base = index * 8;
		for (int i = 0; i < 4; i++) {
			polygonData[base + i * 2] = polygonX[i];
			polygonData[base + i * 2 + 1] = polygonY[i];
		}
		polygonPaints[index] = paintIndex;
		polygonCount++;
		return index;
	}

	/**
	 * 切り出し矩形 (画像の転送元範囲) をテーブルへ登録し、索引を返す。
	 * ゆっくりのレイヤー描画は、高さ補正 (tz) によって転送元範囲の下端が
	 * 画像の高さを超える (または縮む) ため、転送先矩形だけでは再現できない。
	 * {@link #KIND_CROP_BLIT} エントリの補助索引がこのテーブルを指す。
	 *
	 * @param sx1 転送元の左端
	 * @param sy1 転送元の上端
	 * @param sx2 転送元の右端
	 * @param sy2 転送元の下端
	 * @return 切り出し矩形テーブルへの索引
	 */
	public int addCropRect(int sx1, int sy1, int sx2, int sy2) {
		if ((cropCount + 1) * CROP_STRIDE > cropData.length) {
			cropData = Arrays.copyOf(cropData, cropData.length * 2);
		}
		int index = cropCount;
		int base = index * CROP_STRIDE;
		cropData[base] = sx1;
		cropData[base + 1] = sy1;
		cropData[base + 2] = sx2;
		cropData[base + 3] = sy2;
		cropCount++;
		return index;
	}

	/**
	 * 切り出し矩形の件数を返す。
	 *
	 * @return 件数
	 */
	public int getCropCount() {
		return cropCount;
	}

	/**
	 * 切り出し矩形の 1 要素を返す。
	 *
	 * @param cropIndex 切り出し矩形索引
	 * @param offset エントリ内の位置 (0=sx1、1=sy1、2=sx2、3=sy2)
	 * @return 要素の値
	 */
	public int getCropValue(int cropIndex, int offset) {
		return cropData[cropIndex * CROP_STRIDE + offset];
	}

	/**
	 * フィールド図形 (畑 / 池 / ベルトコンベア) のエントリを追加する。
	 *
	 * @param kind 図形種別 ({@link #SHAPE_FILL_PAINT} 等)
	 * @param polygonX 4 点の X 座標
	 * @param polygonY 4 点の Y 座標
	 * @param paintIndex ペイントテーブルへの索引 (-1 でなし)
	 * @param argb 色 (ARGB)。色指定の図形で使う
	 */
	public void addFieldShape(int kind, int[] polygonX, int[] polygonY, int paintIndex, int argb) {
		fieldShapeData = ensureShapeCapacity(fieldShapeData, fieldShapeCount);
		writeShape(fieldShapeData, fieldShapeCount, kind, polygonX, polygonY, paintIndex, argb);
		fieldShapeCount++;
	}

	/**
	 * バリア (直線) のエントリを追加する。バリアはプラットフォームの後に
	 * 描かれるため、フィールド図形とは別の列で保持する (旧経路の描画順序と同一)。
	 *
	 * @param sx 始点 X
	 * @param sy 始点 Y
	 * @param ex 終点 X
	 * @param ey 終点 Y
	 * @param argb 線の色 (ARGB)
	 */
	public void addBarrier(int sx, int sy, int ex, int ey, int argb) {
		barrierData = ensureShapeCapacity(barrierData, barrierCount);
		int base = barrierCount * SHAPE_STRIDE;
		barrierData[base] = SHAPE_LINE_COLOR;
		barrierData[base + 1] = sx;
		barrierData[base + 2] = sy;
		barrierData[base + 3] = ex;
		barrierData[base + 4] = ey;
		barrierData[base + 5] = 0;
		barrierData[base + 6] = 0;
		barrierData[base + 7] = 0;
		barrierData[base + 8] = 0;
		barrierData[base + 9] = -1;
		barrierData[base + 10] = argb;
		barrierCount++;
	}

	private static int[] ensureShapeCapacity(int[] data, int count) {
		if ((count + 1) * SHAPE_STRIDE <= data.length) {
			return data;
		}
		return Arrays.copyOf(data, data.length * 2);
	}

	private static void writeShape(int[] data, int index, int kind, int[] polygonX, int[] polygonY,
			int paintIndex, int argb) {
		int base = index * SHAPE_STRIDE;
		data[base] = kind;
		for (int i = 0; i < 4; i++) {
			data[base + 1 + i * 2] = polygonX[i];
			data[base + 2 + i * 2] = polygonY[i];
		}
		data[base + 9] = paintIndex;
		data[base + 10] = argb;
	}

	/**
	 * スナップショット連番を返す。
	 *
	 * @return 連番
	 */
	public long getSeq() {
		return seq;
	}

	/**
	 * 構築時点の世界世代を返す。
	 *
	 * @return 世界世代
	 */
	public int getWorldGeneration() {
		return worldGeneration;
	}

	/**
	 * 空グラデーション選択用の時刻状態 (ordinal) を返す。
	 *
	 * @return 時刻状態
	 */
	public int getDayState() {
		return dayState;
	}

	/**
	 * 時刻状態をセットする。
	 *
	 * @param dayState 時刻状態 (ordinal)
	 */
	public void setDayState(int dayState) {
		this.dayState = dayState;
	}

	/**
	 * 背景画像を返す。
	 *
	 * @return 背景画像 (未ロードなら null)
	 */
	public BufferedImage getBackgroundImage() {
		return backgroundImage;
	}

	/**
	 * 背景画像とその変換をセットする。変換は値コピーして保持する。
	 *
	 * @param image 背景画像 (null 可)
	 * @param transform 背景の変換 (null 可)
	 */
	public void setBackground(BufferedImage image, AffineTransform transform) {
		backgroundImage = image;
		backgroundTransform = transform == null ? null : new AffineTransform(transform);
	}

	/**
	 * 背景の変換 (値コピー) を返す。
	 *
	 * @return 背景の変換 (未設定なら null)
	 */
	public AffineTransform getBackgroundTransform() {
		return backgroundTransform;
	}

	/**
	 * プレイヤーがアイテムを所持しているかを返す (カーソル描画の分岐用)。
	 *
	 * @return 所持していれば true
	 */
	public boolean isHoldItem() {
		return holdItem;
	}

	/**
	 * 所持アイテム有無をセットする。
	 *
	 * @param holdItem 所持していれば true
	 */
	public void setHoldItem(boolean holdItem) {
		this.holdItem = holdItem;
	}

	/**
	 * 選択中個体の ID を返す。
	 *
	 * @return 選択中個体の uniqueId。無しは -1
	 */
	public int getSelectedId() {
		return selectedId;
	}

	/**
	 * 選択中個体の情報をセットする (選択マーカー描画用)。
	 * 矩形は解決済みのスクリーン矩形 (従来経路が個体の screenRect から
	 * 読んでいた値そのもの) を値コピーする。
	 *
	 * @param id 選択中個体の uniqueId
	 * @param x スクリーン矩形の X
	 * @param y スクリーン矩形の Y
	 * @param w スクリーン矩形の幅
	 * @param h スクリーン矩形の高さ
	 * @param ageMod マーカーアニメ用の age % 4
	 */
	public void setSelected(int id, int x, int y, int w, int h, int ageMod) {
		selectedId = id;
		selectedRect[0] = x;
		selectedRect[1] = y;
		selectedRect[2] = w;
		selectedRect[3] = h;
		selectedAgeMod = ageMod;
	}

	/**
	 * 選択中個体のスクリーン矩形の 1 要素を返す。
	 *
	 * @param offset 矩形内の位置 (0=X、1=Y、2=幅、3=高さ)
	 * @return 要素の値
	 */
	public int getSelectedRectValue(int offset) {
		return selectedRect[offset];
	}

	/**
	 * 選択マーカーアニメ用の age % 4 を返す。
	 *
	 * @return age % 4
	 */
	public int getSelectedAgeMod() {
		return selectedAgeMod;
	}

	/**
	 * 画像テーブルを返す。
	 *
	 * @return 画像のリスト (索引 = テーブル位置)
	 */
	public List<BufferedImage> getImages() {
		return images;
	}

	/**
	 * 変換テーブルを返す。
	 *
	 * @return 変換のリスト (索引 = テーブル位置)
	 */
	public List<AffineTransform> getTransforms() {
		return transforms;
	}

	/**
	 * ペイントテーブルを返す。
	 *
	 * @return ペイントのリスト (索引 = テーブル位置)
	 */
	public List<Paint> getPaints() {
		return paints;
	}

	/**
	 * ポリゴンの件数を返す。
	 *
	 * @return 件数
	 */
	public int getPolygonCount() {
		return polygonCount;
	}

	/**
	 * ポリゴンの 1 点の座標を返す。
	 *
	 * @param polygonIndex ポリゴン索引
	 * @param pointIndex 点の位置 (0..3)
	 * @param isY true で Y 座標、false で X 座標
	 * @return 座標
	 */
	public int getPolygonPoint(int polygonIndex, int pointIndex, boolean isY) {
		return polygonData[polygonIndex * 8 + pointIndex * 2 + (isY ? 1 : 0)];
	}

	/**
	 * ポリゴンの塗りペイント索引を返す。
	 *
	 * @param polygonIndex ポリゴン索引
	 * @return ペイントテーブルへの索引 (-1 でなし)
	 */
	public int getPolygonPaintIndex(int polygonIndex) {
		return polygonPaints[polygonIndex];
	}

	/**
	 * 床ビルボードの描画リストを返す。
	 *
	 * @return 描画リスト
	 */
	public DrawEntryList getFloorBillboards() {
		return floorBillboards;
	}

	/**
	 * 天井ビルボードの描画リストを返す。
	 *
	 * @return 描画リスト
	 */
	public DrawEntryList getCeilingBillboards() {
		return ceilingBillboards;
	}

	/**
	 * プラットフォーム層の描画リストを返す。
	 *
	 * @return 描画リスト
	 */
	public DrawEntryList getPlatforms() {
		return platforms;
	}

	/**
	 * ソート済みエンティティ層の描画リストを返す。
	 *
	 * @return 描画リスト
	 */
	public DrawEntryList getSortedEntries() {
		return sortedEntries;
	}

	/**
	 * 前面エフェクトの描画リストを返す。
	 *
	 * @return 描画リスト
	 */
	public DrawEntryList getFrontEffects() {
		return frontEffects;
	}

	/**
	 * フィールド図形の件数を返す。
	 *
	 * @return 件数
	 */
	public int getFieldShapeCount() {
		return fieldShapeCount;
	}

	/**
	 * フィールド図形エントリの 1 要素を返す。
	 *
	 * @param shapeIndex 図形索引
	 * @param offset エントリ内の位置 (0=種別、1..8=4 点 xy、9=ペイント索引、10=色)
	 * @return 要素の値
	 */
	public int getFieldShapeValue(int shapeIndex, int offset) {
		return fieldShapeData[shapeIndex * SHAPE_STRIDE + offset];
	}

	/**
	 * バリアの件数を返す。
	 *
	 * @return 件数
	 */
	public int getBarrierCount() {
		return barrierCount;
	}

	/**
	 * バリアエントリの 1 要素を返す (レイアウトはフィールド図形と共通)。
	 *
	 * @param barrierIndex バリア索引
	 * @param offset エントリ内の位置 (0=種別、1..4=始点・終点 xy、9=ペイント索引、10=色)
	 * @return 要素の値
	 */
	public int getBarrierValue(int barrierIndex, int offset) {
		return barrierData[barrierIndex * SHAPE_STRIDE + offset];
	}

	/**
	 * ピン留め個体の矩形 (ターゲットマーク描画用) を追加する。
	 * 値は従来経路が個体の screenRect から読んでいた解決済みの値そのもの。
	 *
	 * @param x 矩形の X
	 * @param y 矩形の Y
	 * @param w 矩形の幅
	 * @param h 矩形の高さ
	 */
	public void addPinnedRect(int x, int y, int w, int h) {
		if ((pinnedCount + 1) * PINNED_STRIDE > pinnedData.length) {
			pinnedData = Arrays.copyOf(pinnedData, pinnedData.length * 2);
		}
		int base = pinnedCount * PINNED_STRIDE;
		pinnedData[base] = x;
		pinnedData[base + 1] = y;
		pinnedData[base + 2] = w;
		pinnedData[base + 3] = h;
		pinnedCount++;
	}

	/**
	 * ピン留め矩形の件数を返す。
	 *
	 * @return 件数
	 */
	public int getPinnedCount() {
		return pinnedCount;
	}

	/**
	 * ピン留め矩形の 1 要素を返す。
	 *
	 * @param pinnedIndex ピン留め索引
	 * @param offset エントリ内の位置 (0=X、1=Y、2=幅、3=高さ)
	 * @return 要素の値
	 */
	public int getPinnedValue(int pinnedIndex, int offset) {
		return pinnedData[pinnedIndex * PINNED_STRIDE + offset];
	}

	/**
	 * 吹き出しメッセージのエントリを追加する。文字列は不変のため参照のまま、
	 * 色は {@code Color4y} から ARGB 値化して保持する。ストロークは
	 * 描画専用に使われる不変オブジェクトのため参照のまま保持する。
	 *
	 * @param text 吹き出し本文
	 * @param rectX 個体のスクリーン矩形の X (吹き出し位置計算用)
	 * @param rectY 個体のスクリーン矩形の Y
	 * @param fontSize 文字サイズ (120 は特殊フォント分岐)
	 * @param boxArgb 枠の塗り色 (ARGB)
	 * @param lineArgb 枠と文字の色 (ARGB)
	 * @param stroke 枠のストローク (null 可)
	 */
	public void addMessage(String text, int rectX, int rectY, int fontSize, int boxArgb,
			int lineArgb, Stroke stroke) {
		if ((messageCount + 1) * MESSAGE_STRIDE > messageData.length) {
			messageData = Arrays.copyOf(messageData, messageData.length * 2);
		}
		int base = messageCount * MESSAGE_STRIDE;
		messageData[base + MESSAGE_RECT_X] = rectX;
		messageData[base + MESSAGE_RECT_Y] = rectY;
		messageData[base + MESSAGE_FONT_SIZE] = fontSize;
		messageData[base + MESSAGE_BOX_ARGB] = boxArgb;
		messageData[base + MESSAGE_LINE_ARGB] = lineArgb;
		messageTexts.add(text);
		messageStrokes.add(stroke);
		messageCount++;
	}

	/**
	 * メッセージの件数を返す。
	 *
	 * @return 件数
	 */
	public int getMessageCount() {
		return messageCount;
	}

	/**
	 * 一次走査用のヒット判定列を返す。
	 *
	 * @return 一次走査用エントリ列
	 */
	public HitEntryList getHitEntries() {
		return hitEntries;
	}

	/**
	 * プラットフォーム二次走査用のヒット判定列を返す。
	 *
	 * @return 二次走査用エントリ列
	 */
	public HitEntryList getPlatformHitEntries() {
		return platformHitEntries;
	}

	/** ヒット判定エントリを追加・取得する再利用可能なフラット配列。 */
	public static final class HitEntryList {
		private int[] data = new int[HIT_STRIDE * 16];
		private int count;

		/** @param entry ヒット判定エントリ */
		public void add(int[] entry) {
			if (entry.length < HIT_STRIDE) {
				throw new IllegalArgumentException("hit entry is shorter than HIT_STRIDE");
			}
			if ((count + 1) * HIT_STRIDE > data.length) {
				data = Arrays.copyOf(data, data.length * 2);
			}
			System.arraycopy(entry, 0, data, count * HIT_STRIDE, HIT_STRIDE);
			count++;
		}

		/** @return エントリ件数 */
		public int getCount() {
			return count;
		}

		/** @param index エントリ索引 @param offset ストライド内位置 @return 値 */
		public int getValue(int index, int offset) {
			return data[index * HIT_STRIDE + offset];
		}

		/** 件数を 0 にし、配列容量は保持する。 */
		public void clear() {
			count = 0;
		}
	}

	/**
	 * メッセージの本文を返す。
	 *
	 * @param messageIndex メッセージ索引
	 * @return 本文
	 */
	public String getMessageText(int messageIndex) {
		return messageTexts.get(messageIndex);
	}

	/**
	 * メッセージエントリの 1 要素を返す。
	 *
	 * @param messageIndex メッセージ索引
	 * @param offset エントリ内の位置 ({@link #MESSAGE_RECT_X} 等)
	 * @return 要素の値
	 */
	public int getMessageValue(int messageIndex, int offset) {
		return messageData[messageIndex * MESSAGE_STRIDE + offset];
	}

	/**
	 * メッセージの枠ストロークを返す。
	 *
	 * @param messageIndex メッセージ索引
	 * @return ストローク (未設定なら null)
	 */
	public Stroke getMessageStroke(int messageIndex) {
		return messageStrokes.get(messageIndex);
	}

	/**
	 * 描画エントリのフラット列。1 エントリは「画像 1 枚を矩形へ blit する」
	 * 単位まで分解した値の組 (画像索引、矩形、種別、所有 ID、補助索引)。
	 * バッファ再利用のため、件数を数えて使い回す。
	 */
	public static final class DrawEntryList {
		private int[] data = new int[ENTRY_STRIDE * 64];
		private int count;

		/**
		 * エントリを 1 件追加する。
		 *
		 * @param imageIndex 画像テーブルへの索引 (-1 で画像なし)
		 * @param x 描画矩形の X
		 * @param y 描画矩形の Y
		 * @param w 描画矩形の幅
		 * @param h 描画矩形の高さ
		 * @param kind 種別 ({@link FrameSnapshot#KIND_BLIT} 等)
		 * @param ownerId 所有個体の ID (ゆっくり以外は objId)
		 * @param aux 補助索引 (ビルボードは変換索引、ポリゴンはポリゴン索引)
		 */
		public void add(int imageIndex, int x, int y, int w, int h, int kind, int ownerId, int aux) {
			if ((count + 1) * ENTRY_STRIDE > data.length) {
				data = Arrays.copyOf(data, data.length * 2);
			}
			int base = count * ENTRY_STRIDE;
			data[base + ENTRY_IMAGE] = imageIndex;
			data[base + ENTRY_X] = x;
			data[base + ENTRY_Y] = y;
			data[base + ENTRY_W] = w;
			data[base + ENTRY_H] = h;
			data[base + ENTRY_KIND] = kind;
			data[base + ENTRY_OWNER] = ownerId;
			data[base + ENTRY_AUX] = aux;
			count++;
		}

		/** 件数を 0 に戻す (容量は保持する)。 */
		public void clear() {
			count = 0;
		}

		/**
		 * 件数を返す。
		 *
		 * @return 件数
		 */
		public int getCount() {
			return count;
		}

		/**
		 * エントリの画像索引を返す。
		 *
		 * @param index エントリ位置
		 * @return 画像テーブルへの索引 (-1 で画像なし)
		 */
		public int getImageIndex(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_IMAGE];
		}

		/**
		 * エントリの描画矩形 X を返す。
		 *
		 * @param index エントリ位置
		 * @return X
		 */
		public int getX(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_X];
		}

		/**
		 * エントリの描画矩形 Y を返す。
		 *
		 * @param index エントリ位置
		 * @return Y
		 */
		public int getY(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_Y];
		}

		/**
		 * エントリの描画矩形の幅を返す。
		 *
		 * @param index エントリ位置
		 * @return 幅
		 */
		public int getW(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_W];
		}

		/**
		 * エントリの描画矩形の高さを返す。
		 *
		 * @param index エントリ位置
		 * @return 高さ
		 */
		public int getH(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_H];
		}

		/**
		 * エントリの種別を返す。
		 *
		 * @param index エントリ位置
		 * @return 種別
		 */
		public int getKind(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_KIND];
		}

		/**
		 * エントリの所有個体 ID を返す。
		 *
		 * @param index エントリ位置
		 * @return 所有 ID
		 */
		public int getOwnerId(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_OWNER];
		}

		/**
		 * エントリの補助索引を返す。
		 *
		 * @param index エントリ位置
		 * @return 補助索引
		 */
		public int getAux(int index) {
			return data[index * ENTRY_STRIDE + ENTRY_AUX];
		}
	}
}
