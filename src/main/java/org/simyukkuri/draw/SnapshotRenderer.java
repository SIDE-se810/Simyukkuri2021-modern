package org.simyukkuri.draw;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.LinearGradientPaint;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import org.simyukkuri.SimYukkuri;
import org.simyukkuri.command.GadgetMenu;
import org.simyukkuri.command.GadgetMenu.GadgetMenuChoice;
import org.simyukkuri.command.GadgetMenu.MainCategoryName;
import org.simyukkuri.entity.core.living.yukkuri.Yukkuri;
import org.simyukkuri.entity.core.world.item.BeltconveyorObj;
import org.simyukkuri.field.FieldShape;
import org.simyukkuri.field.impl.Barrier;
import org.simyukkuri.field.impl.Beltconveyor;
import org.simyukkuri.field.impl.Farm;
import org.simyukkuri.field.impl.Pool;
import org.simyukkuri.system.IconPool;
import org.simyukkuri.system.LoggerYukkuri;
import org.simyukkuri.system.PerformanceMetrics;
import org.simyukkuri.ui.MainCommandUi;

/**
 * スナップショット DTO の本番コンシューマ (Phase 2 ロック分離、U3).
 *
 * <p>{@code renderpath = snapshot} のとき、EDT は {@code SimYukkuri.lock} を
 * 取らず、{@link SnapshotExchange} から最新の {@link FrameSnapshot} を取得して
 * 画像の blit だけを行う。世界状態の解決 (レイヤー選択・矩形計算・ソート) は
 * ゲームスレッド側の {@link SnapshotBuilder} が済ませてあり、ここでは
 * Entity / Sprite 等の可変オブジェクトには一切触らない。
 *
 * <p>例外は選択中個体のステータス表示 (showStatus) で、設計決定点 2 に従い
 * 短時間のロック読みで残す。保持は getter 群の実行分のみで、描画本体は
 * ロックの外にある。
 *
 * <p>DTO がまだ無い (起動直後) 場合と、世界世代が合わない (世界切替直後)
 * 場合は、そのフレームの描画をスキップする (設計ドキュメント §5.5)。
 * 世代の更新を実際のロード経路へ配線するのは U5 で、それまでは世代は
 * 常に一致する。
 *
 * <p>計測系列との対応: ロックを取らないため、{@code renderLockWait} は
 * 描画開始までの時間 (showStatus の短時間ロック待ちを含む) として、
 * {@code renderLockHold} は DTO 消費にかかった描画時間として記録する。
 */
final class SnapshotRenderer {

	private final int[] polygonX = new int[4];
	private final int[] polygonY = new int[4];

	/**
	 * スナップショット経路で 1 フレームを描画する。
	 *
	 * @param pane 描画先パネル
	 * @param g パネルの Graphics
	 */
	void render(MyPane pane, Graphics g) {
		long waitStart = PerformanceMetrics.startSample();
		updateSelectedStatus();
		SnapshotExchange exchange = SnapshotExchange.getInstance();
		FrameSnapshot snapshot = exchange.acquireLatest();
		try {
			if (snapshot == null || snapshot.getWorldGeneration() != exchange.getWorldGeneration()) {
				return;
			}
			Graphics2D g2 = (Graphics2D) g;
			g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, pane.getRenderScale());
			long holdStart = PerformanceMetrics.renderLockAcquired(waitStart);
			try {
				drawWorld(pane, snapshot);
				Point mousePos = pane.getMousePosition();
				drawBackBufferOverlays(pane, snapshot, mousePos);
				drawScreenOverlays(pane, g2, snapshot, mousePos);
			} finally {
				PerformanceMetrics.renderLockReleased(holdStart);
			}
		} finally {
			exchange.release(snapshot);
		}
	}

	/**
	 * 選択中個体の検証とステータス表示を行う (決定点 2: 短時間のロック読み)。
	 * 従来経路が描画冒頭で行っていた「除去済みなら選択解除、そうでなければ
	 * showStatus」と同じ処理を、ロック保持をこの範囲だけに絞って行う。
	 *
	 * <p>未選択の間はロック自体を取りにいかない。選択の有無は
	 * {@code MyPane.selectBody} (volatile) をロックなしで読み、選択がある
	 * 場合だけロックに入って再読込する。A/B 計測 (2027-01-01) で、未選択でも
	 * 無条件にロックを取る旧実装では、ロングステップと衝突したフレームの
	 * 描画開始がステップ完了まで遅れることが判明したための対処。
	 * DTO の選択ヘッダ (selectedId) で代替しなかったのは、除去された個体が
	 * 次回構築から DTO に現れなくなるため、「未選択」と「選択個体が除去
	 * された」を区別できず、後者の選択解除が走らなくなるからである。
	 *
	 * <p>前段チェックの直後に選択が入った場合は次フレームで処理される
	 * (クリックハンドラ自体が即時に showStatus を呼ぶため体感差はない)。
	 * 前段チェックの直後に選択が解除された場合は、ロック内の再読込で
	 * null を見て何もしない。
	 */
	private void updateSelectedStatus() {
		if (MyPane.getSelectedYukkuri() == null) {
			return;
		}
		synchronized (SimYukkuri.lock) {
			Yukkuri selected = MyPane.getSelectedYukkuri();
			if (selected != null) {
				if (selected.isRemoved()) {
					MyPane.setSelectedYukkuri(null);
				} else {
					MainCommandUi.showStatus(selected);
				}
			}
		}
	}

	/**
	 * 世界層 (背景から天井まで) をバックバッファへ描く。
	 * 描画順序は従来経路と同一: 背景 → 床 → フィールド図形 →
	 * プラットフォーム → バリア → ソート済みエンティティ → 前面エフェクト → 天井。
	 *
	 * @param pane 描画先パネル
	 * @param snapshot 消費するスナップショット
	 */
	void drawWorld(MyPane pane, FrameSnapshot snapshot) {
		Graphics2D g2 = pane.getBackBufferG2();
		Rectangle4y dispArea = Translate.getDisplayArea();
		g2.setClip(dispArea.getX(), dispArea.getY(), dispArea.getWidth(), dispArea.getHeight());
		g2.drawImage(snapshot.getBackgroundImage(), snapshot.getBackgroundTransform(), pane);
		drawEntries(g2, pane, snapshot, snapshot.getFloorBillboards());
		drawFieldShapes(g2, snapshot);
		drawEntries(g2, pane, snapshot, snapshot.getPlatforms());
		drawBarriers(g2, snapshot);
		drawEntries(g2, pane, snapshot, snapshot.getSortedEntries());
		drawEntries(g2, pane, snapshot, snapshot.getFrontEffects());
		drawEntries(g2, pane, snapshot, snapshot.getCeilingBillboards());
	}

	/**
	 * バックバッファ上のオーバーレイ (ターゲットマーク、選択マーカー、
	 * 所持アイテムカーソル、ガジェットプレビュー) を描く。
	 * マウス位置とガジェット状態は EDT ローカルのためロックは不要。
	 *
	 * @param pane 描画先パネル
	 * @param snapshot 消費するスナップショット
	 * @param mousePos パネル上のマウス位置 (パネル外なら null)
	 */
	void drawBackBufferOverlays(MyPane pane, FrameSnapshot snapshot, Point mousePos) {
		Graphics2D g2 = pane.getBackBufferG2();
		if (MyPane.isEnableTarget()) {
			Image[] cursor = IconPool.getCursorIconImageArray();
			int cursorBaseIndex = IconPool.CursorIcon.CUR_LB.ordinal();
			for (int i = 0; i < snapshot.getPinnedCount(); i++) {
				int rectX = snapshot.getPinnedValue(i, 0);
				int rectY = snapshot.getPinnedValue(i, 1);
				int rectW = snapshot.getPinnedValue(i, 2);
				g2.drawImage(cursor[cursorBaseIndex + 1], rectX, rectY, pane);
				g2.drawImage(cursor[cursorBaseIndex + 0], rectX, rectY + rectW - 20, pane);
				g2.drawImage(cursor[cursorBaseIndex + 2], rectX + rectW - 20, rectY + rectW - 20,
						pane);
				g2.drawImage(cursor[cursorBaseIndex + 3], rectX + rectW - 20, rectY, pane);
			}
		}

		Yukkuri selected = MyPane.getSelectedYukkuri();
		if (snapshot.getSelectedId() >= 0 && selected != null
				&& selected.getUniqueId() == snapshot.getSelectedId()) {
			Image[] select = IconPool.getCursorIconImageArray();
			int st = IconPool.CursorIcon.SEL_0.ordinal();
			int rectX = snapshot.getSelectedRectValue(0);
			int rectY = snapshot.getSelectedRectValue(1);
			int rectW = snapshot.getSelectedRectValue(2);
			int rectH = snapshot.getSelectedRectValue(3);
			int x = rectX + (rectW >> 1) - 12;
			int y = rectY + rectH + 2;
			g2.drawImage(select[st + snapshot.getSelectedAgeMod()], x, y, pane);
		}

		if (snapshot.isHoldItem() && mousePos != null) {
			g2.translate(mousePos.x, mousePos.y);
			g2.setStroke(MyPane.getItemCurStroke());
			g2.setColor(MyPane.getItemCurColor());
			g2.draw(MyPane.getItemCurShape());
			g2.translate(-mousePos.x, -mousePos.y);
		}

		drawGadgetPreviews(pane);
	}

	/**
	 * 画面空間への合成とオーバーレイ (空グラデーション、吹き出しメッセージ、
	 * ヘルプ、ログ) を描く。
	 *
	 * @param pane 描画先パネル
	 * @param g2 パネルの Graphics2D
	 * @param snapshot 消費するスナップショット
	 * @param mousePos パネル上のマウス位置 (パネル外なら null)
	 */
	void drawScreenOverlays(MyPane pane, Graphics2D g2, FrameSnapshot snapshot, Point mousePos) {
		Rectangle4y dispArea = Translate.getDisplayArea();
		g2.drawImage(pane.getBackBufferImage(), 0, 0, Translate.getCanvasW(), Translate.getCanvasH(),
				dispArea.getX(), dispArea.getY(), dispArea.getX() + dispArea.getWidth(),
				dispArea.getY() + dispArea.getHeight(), pane);

		LinearGradientPaint sky = TerrainField.getSkyGrad(snapshot.getDayState());
		if (sky != null) {
			g2.setPaint(sky);
			g2.fillRect(0, 0, Translate.getFieldW() * 100 / Translate.getWorldScale(),
					Translate.getFieldH() * 100 / Translate.getWorldScale());
		}

		drawMessages(pane, g2, snapshot);
		drawHelp(pane, g2, mousePos);

		if (LoggerYukkuri.isShow()) {
			LoggerYukkuri.displayLog(g2);
		}
	}

	/**
	 * 描画エントリの列を blit する。種別ごとの描画は従来経路の対応箇所と
	 * 同一の Graphics2D 呼び出しに展開する。
	 *
	 * @param g2 描画先
	 * @param pane イメージオブザーバとして渡すパネル
	 * @param snapshot 消費するスナップショット
	 * @param list 描画エントリの列
	 */
	private void drawEntries(Graphics2D g2, MyPane pane, FrameSnapshot snapshot,
			FrameSnapshot.DrawEntryList list) {
		List<BufferedImage> images = snapshot.getImages();
		for (int i = 0; i < list.getCount(); i++) {
			BufferedImage img = imageAt(images, list.getImageIndex(i));
			switch (list.getKind(i)) {
				case FrameSnapshot.KIND_BILLBOARD:
					if (img != null) {
						g2.drawImage(img, snapshot.getTransforms().get(list.getAux(i)), pane);
					}
					break;
				case FrameSnapshot.KIND_POLYGON:
					drawPolygonEntry(g2, snapshot, list.getAux(i));
					break;
				case FrameSnapshot.KIND_CROP_BLIT:
					if (img != null) {
						int crop = list.getAux(i);
						g2.drawImage(img, list.getX(i), list.getY(i),
								list.getX(i) + list.getW(i), list.getY(i) + list.getH(i),
								snapshot.getCropValue(crop, 0), snapshot.getCropValue(crop, 1),
								snapshot.getCropValue(crop, 2), snapshot.getCropValue(crop, 3),
								pane);
					}
					break;
				case FrameSnapshot.KIND_BLIT:
				case FrameSnapshot.KIND_SHADOW:
				default:
					if (img != null) {
						g2.drawImage(img, list.getX(i), list.getY(i), list.getW(i),
								list.getH(i), pane);
					}
					break;
			}
		}
	}

	/**
	 * ポリゴンエントリ (プラットフォーム面) を塗る。
	 *
	 * @param g2 描画先
	 * @param snapshot 消費するスナップショット
	 * @param polygonIndex ポリゴンテーブルの索引
	 */
	private void drawPolygonEntry(Graphics2D g2, FrameSnapshot snapshot, int polygonIndex) {
		int paintIndex = snapshot.getPolygonPaintIndex(polygonIndex);
		if (paintIndex >= 0) {
			g2.setPaint(snapshot.getPaints().get(paintIndex));
		}
		for (int p = 0; p < 4; p++) {
			polygonX[p] = snapshot.getPolygonPoint(polygonIndex, p, false);
			polygonY[p] = snapshot.getPolygonPoint(polygonIndex, p, true);
		}
		g2.fillPolygon(polygonX, polygonY, 4);
	}

	private static BufferedImage imageAt(List<BufferedImage> images, int imageIndex) {
		if (imageIndex < 0 || imageIndex >= images.size()) {
			return null;
		}
		return images.get(imageIndex);
	}

	/**
	 * フィールド図形 (畑 / 池 / ベルトコンベア) を塗る。テクスチャが
	 * 未ロードでペイント索引が無い場合は、従来経路が共有テクスチャを
	 * そのまま使うのと異なり、ペイントを変更せずに塗る (実環境では
	 * 常にロード済みのため到達しない)。
	 *
	 * @param g2 描画先
	 * @param snapshot 消費するスナップショット
	 */
	private void drawFieldShapes(Graphics2D g2, FrameSnapshot snapshot) {
		for (int i = 0; i < snapshot.getFieldShapeCount(); i++) {
			if (snapshot.getFieldShapeValue(i, 0) != FrameSnapshot.SHAPE_FILL_PAINT) {
				continue;
			}
			int paintIndex = snapshot.getFieldShapeValue(i, 9);
			if (paintIndex >= 0) {
				g2.setPaint(snapshot.getPaints().get(paintIndex));
			}
			for (int p = 0; p < 4; p++) {
				polygonX[p] = snapshot.getFieldShapeValue(i, 1 + p * 2);
				polygonY[p] = snapshot.getFieldShapeValue(i, 2 + p * 2);
			}
			g2.fillPolygon(polygonX, polygonY, 4);
		}
	}

	/**
	 * バリア (直線) を描く。従来経路と同じく壁用ストロークを設定し、
	 * 描き終えたら標準ストロークへ戻す。
	 *
	 * @param g2 描画先
	 * @param snapshot 消費するスナップショット
	 */
	private void drawBarriers(Graphics2D g2, FrameSnapshot snapshot) {
		g2.setStroke(Barrier.WALL_STROKE);
		for (int i = 0; i < snapshot.getBarrierCount(); i++) {
			g2.setColor(new Color(snapshot.getBarrierValue(i, 10)));
			g2.drawLine(snapshot.getBarrierValue(i, 1), snapshot.getBarrierValue(i, 2),
					snapshot.getBarrierValue(i, 3), snapshot.getBarrierValue(i, 4));
		}
		g2.setStroke(MyPane.getDefaultStroke());
	}

	/**
	 * 吹き出しメッセージを描く。位置計算と描画手順は従来経路と同一で、
	 * 個体の状態は DTO に取り込まれた値から読む。
	 *
	 * @param pane 描画先パネル
	 * @param g2 パネルの Graphics2D
	 * @param snapshot 消費するスナップショット
	 */
	private void drawMessages(MyPane pane, Graphics2D g2, FrameSnapshot snapshot) {
		for (int i = 0; i < snapshot.getMessageCount(); i++) {
			String message = snapshot.getMessageText(i);
			int fontSize = snapshot.getMessageValue(i, FrameSnapshot.MESSAGE_FONT_SIZE);
			if (fontSize == 120) {
				g2.setFont(MyPane.getNegiFont());
			} else {
				g2.setFont(new Font(Font.MONOSPACED, Font.PLAIN, fontSize));
			}
			int width = Math.min(message.length(), MyPane.MSG_BOX_CHAR_NUM) * fontSize;
			int height = pane.drawStringMultiLine(g2, message, 0, 0, width, false);
			Translate.transFieldToCanvas(
					snapshot.getMessageValue(i, FrameSnapshot.MESSAGE_RECT_X),
					snapshot.getMessageValue(i, FrameSnapshot.MESSAGE_RECT_Y), pane.getPosTmp());
			int wx = pane.getPosTmp()[0] + 14;
			int wy = pane.getPosTmp()[1] - height - 4;
			g2.setColor(new Color(snapshot.getMessageValue(i, FrameSnapshot.MESSAGE_BOX_ARGB),
					true));
			g2.fillRoundRect(wx, wy, width + 8, height + 8, 8, 8);
			g2.setColor(new Color(snapshot.getMessageValue(i, FrameSnapshot.MESSAGE_LINE_ARGB),
					true));
			if (snapshot.getMessageStroke(i) != null) {
				g2.setStroke(snapshot.getMessageStroke(i));
			}
			g2.drawRoundRect(wx, wy, width + 8, height + 8, 8, 8);
			g2.setStroke(MyPane.getDefaultStroke());
			g2.setColor(new Color(snapshot.getMessageValue(i, FrameSnapshot.MESSAGE_LINE_ARGB),
					true));
			pane.drawStringMultiLine(g2, message, wx + 4, wy + 4, width, true);
			g2.setFont(MyPane.getDefaultFont());
		}
	}

	/**
	 * ガジェットの設置プレビューを描く。プレビュー座標は EDT のマウス
	 * ハンドラが書く静的状態で、世界状態ではないためロックは不要。
	 *
	 * @param pane 描画先パネル
	 */
	private void drawGadgetPreviews(MyPane pane) {
		Graphics2D g2 = pane.getBackBufferG2();
		GadgetMenuChoice curGadget = GadgetMenu.getCurrentGadget();
		if (curGadget != null && curGadget.getGroup() == MainCategoryName.BARRIER) {
			if ((SimYukkuri.fieldSx >= 0) && (SimYukkuri.fieldSy >= 0)
					&& (SimYukkuri.fieldEx >= 0) && (SimYukkuri.fieldEy >= 0)) {
				g2.setStroke(FieldShape.PREVIEW_STROKE);
				g2.setColor(FieldShape.PREVIEW_COLOR);
				switch (curGadget) {
					case GAP_MINI:
					case GAP_BIG:
					case NET_MINI:
					case NET_BIG:
					case WALL:
					case ITEM:
					case NO_UNUN:
					case KEKKAI:
						Barrier.drawPreview(g2, SimYukkuri.fieldSx, SimYukkuri.fieldSy,
								SimYukkuri.fieldEx, SimYukkuri.fieldEy);
						break;
					case POOL:
						Pool.drawPreview(g2, SimYukkuri.fieldSx, SimYukkuri.fieldSy,
								SimYukkuri.fieldEx, SimYukkuri.fieldEy);
						break;
					case FARM:
						Farm.drawPreview(g2, SimYukkuri.fieldSx, SimYukkuri.fieldSy,
								SimYukkuri.fieldEx, SimYukkuri.fieldEy);
						break;
					case BELTCONVEYOR:
						Beltconveyor.drawPreview(g2, SimYukkuri.fieldSx, SimYukkuri.fieldSy,
								SimYukkuri.fieldEx, SimYukkuri.fieldEy);
						break;
					default:
						break;
				}
			}
		}
		if (curGadget != null && curGadget.getGroup() == MainCategoryName.CONVEYOR) {
			if ((SimYukkuri.fieldSx >= 0) && (SimYukkuri.fieldSy >= 0)
					&& (SimYukkuri.fieldEx >= 0) && (SimYukkuri.fieldEy >= 0)) {
				g2.setStroke(FieldShape.PREVIEW_STROKE);
				g2.setColor(FieldShape.PREVIEW_COLOR);
				switch (curGadget) {
					case BELTCONVEYOR_CUSTOM:
						BeltconveyorObj.drawPreview(g2, SimYukkuri.fieldSx, SimYukkuri.fieldSy,
								SimYukkuri.fieldEx, SimYukkuri.fieldEy);
						break;
					default:
						break;
				}
			}
		}
	}

	/**
	 * ガジェットのヘルプ表示を描く (EDT ローカルの状態のみで完結する)。
	 *
	 * @param pane 描画先パネル
	 * @param g2 パネルの Graphics2D
	 * @param mousePos パネル上のマウス位置 (パネル外なら null)
	 */
	private void drawHelp(MyPane pane, Graphics2D g2, Point mousePos) {
		if (!MyPane.isDisableHelp() && GadgetMenu.getCurrentHelpNum() > 0) {
			if (mousePos != null) {
				g2.setFont(MyPane.getDefaultFont());
				g2.setColor(Color.WHITE);
				g2.fillRoundRect(mousePos.x, mousePos.y + 20, GadgetMenu.getHelpW(),
						GadgetMenu.getHelpH(), 8, 8);
				g2.setColor(Color.BLACK);
				g2.setStroke(MyPane.getDefaultStroke());
				g2.drawRoundRect(mousePos.x, mousePos.y + 20, GadgetMenu.getHelpW(),
						GadgetMenu.getHelpH(), 8, 8);
				for (int i = 0; i < GadgetMenu.getCurrentHelpNum(); i++) {
					int px = mousePos.x + 2;
					int py = mousePos.y + 2 + 20 + (16 * i);
					for (int j = 0; j < GadgetMenu.getCurrentHelpIcon()[i].length; j++) {
						if (GadgetMenu.getCurrentHelpIcon()[i][j] != null) {
							Image helpIcon = GadgetMenu.getHelpIconImage(
									GadgetMenu.getCurrentHelpIcon()[i][j]);
							g2.drawImage(helpIcon, px, py, pane);
							px += GadgetMenu.getCurrentHelpIcon()[i][j].getW();
						} else {
							pane.drawStringMultiLine(g2, GadgetMenu.getCurrentHelpBuf()[i][j], px,
									py, GadgetMenu.getCurrentHelpBuf()[i][j].length() * 12, true);
							px += GadgetMenu.getCurrentHelpBuf()[i][j].length() * 12;
						}
					}
				}
			}
		}
	}
}
