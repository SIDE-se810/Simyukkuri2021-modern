package org.simyukkuri.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.awt.Color;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.simyukkuri.draw.FrameSnapshot.DrawEntryList;

public class FrameSnapshotTest {

	private static BufferedImage newImage() {
		return new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);
	}

	@Test
	@DisplayName("internImage: 同一インスタンスは同じ索引、null は -1")
	public void testInternImageDedup() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		BufferedImage first = newImage();
		BufferedImage second = newImage();
		assertEquals(0, snapshot.internImage(first));
		assertEquals(0, snapshot.internImage(first));
		assertEquals(1, snapshot.internImage(second));
		assertEquals(-1, snapshot.internImage(null));
		assertEquals(2, snapshot.getImages().size());
		assertSame(first, snapshot.getImages().get(0));
		assertSame(second, snapshot.getImages().get(1));
	}

	@Test
	@DisplayName("addTransform: 値コピーして保持し、元の変更の影響を受けない")
	public void testAddTransformCopiesValue() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		AffineTransform source = new AffineTransform(1.0, 0.0, 0.0, 1.0, 30.0, 40.0);
		int index = snapshot.addTransform(source);
		assertEquals(0, index);
		source.setToTranslation(999.0, 999.0);
		assertEquals(30.0, snapshot.getTransforms().get(index).getTranslateX(), 0.001);
		assertEquals(40.0, snapshot.getTransforms().get(index).getTranslateY(), 0.001);
		assertEquals(-1, snapshot.addTransform(null));
	}

	@Test
	@DisplayName("DrawEntryList: 追加と取得、容量拡張後も値が保たれる")
	public void testDrawEntryListAddAndGrow() {
		DrawEntryList list = new DrawEntryList();
		for (int i = 0; i < 200; i++) {
			list.add(i, i + 1, i + 2, i + 3, i + 4, FrameSnapshot.KIND_BLIT, i + 5, i + 6);
		}
		assertEquals(200, list.getCount());
		assertEquals(199, list.getImageIndex(199));
		assertEquals(200, list.getX(199));
		assertEquals(201, list.getY(199));
		assertEquals(202, list.getW(199));
		assertEquals(203, list.getH(199));
		assertEquals(FrameSnapshot.KIND_BLIT, list.getKind(199));
		assertEquals(204, list.getOwnerId(199));
		assertEquals(205, list.getAux(199));
		list.clear();
		assertEquals(0, list.getCount());
	}

	@Test
	@DisplayName("ポリゴンとフィールド図形とバリアの追加と取得")
	public void testPolygonsAndShapes() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(5L, 2);
		int paintIndex = snapshot.addPaint(Color.RED);
		int[] polygonX = { 0, 10, 10, 0 };
		int[] polygonY = { 0, 0, 20, 20 };
		int polygonIndex = snapshot.addPolygon(polygonX, polygonY, paintIndex);
		assertEquals(0, polygonIndex);
		assertEquals(1, snapshot.getPolygonCount());
		assertEquals(10, snapshot.getPolygonPoint(0, 1, false));
		assertEquals(20, snapshot.getPolygonPoint(0, 2, true));
		assertEquals(paintIndex, snapshot.getPolygonPaintIndex(0));

		snapshot.addFieldShape(FrameSnapshot.SHAPE_FILL_PAINT, polygonX, polygonY, paintIndex, 0);
		assertEquals(1, snapshot.getFieldShapeCount());
		assertEquals(FrameSnapshot.SHAPE_FILL_PAINT, snapshot.getFieldShapeValue(0, 0));
		assertEquals(10, snapshot.getFieldShapeValue(0, 3));
		assertEquals(20, snapshot.getFieldShapeValue(0, 6));
		assertEquals(paintIndex, snapshot.getFieldShapeValue(0, 9));

		snapshot.addBarrier(1, 2, 3, 4, 0xFF102030);
		assertEquals(1, snapshot.getBarrierCount());
		assertEquals(FrameSnapshot.SHAPE_LINE_COLOR, snapshot.getBarrierValue(0, 0));
		assertEquals(1, snapshot.getBarrierValue(0, 1));
		assertEquals(4, snapshot.getBarrierValue(0, 4));
		assertEquals(0xFF102030, snapshot.getBarrierValue(0, 10));
	}

	@Test
	@DisplayName("reset: 件数とテーブルが空になり、連番と世代が差し替わる")
	public void testResetClearsContent() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		snapshot.internImage(newImage());
		snapshot.getSortedEntries().add(0, 1, 2, 3, 4, FrameSnapshot.KIND_BLIT, 5, 0);
		snapshot.setHoldItem(true);

		snapshot.reset(9L, 4);
		assertEquals(9L, snapshot.getSeq());
		assertEquals(4, snapshot.getWorldGeneration());
		assertEquals(0, snapshot.getImages().size());
		assertEquals(0, snapshot.getSortedEntries().getCount());
		assertEquals(-1, snapshot.getSelectedId());
		assertNull(snapshot.getBackgroundImage());
	}

	@Test
	@DisplayName("addCropRect: 切り出し矩形が往復し、容量拡張後も値が保たれ、reset で空になる")
	public void testCropRectRoundTrip() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		int first = snapshot.addCropRect(0, 1, 46, 34);
		assertEquals(0, first);
		assertEquals(0, snapshot.getCropValue(first, 0));
		assertEquals(1, snapshot.getCropValue(first, 1));
		assertEquals(46, snapshot.getCropValue(first, 2));
		assertEquals(34, snapshot.getCropValue(first, 3));
		for (int i = 0; i < 200; i++) {
			snapshot.addCropRect(i, i + 1, i + 2, i + 3);
		}
		assertEquals(201, snapshot.getCropCount());
		assertEquals(199, snapshot.getCropValue(200, 0));
		assertEquals(202, snapshot.getCropValue(200, 3));

		snapshot.reset(2L, 0);
		assertEquals(0, snapshot.getCropCount());
	}

	@Test
	@DisplayName("setSelected: 選択中個体の ID・矩形・ageMod が往復し、reset で消える")
	public void testSelectedRoundTrip() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		assertEquals(-1, snapshot.getSelectedId());
		snapshot.setSelected(4242, 10, 20, 30, 40, 3);
		assertEquals(4242, snapshot.getSelectedId());
		assertEquals(10, snapshot.getSelectedRectValue(0));
		assertEquals(20, snapshot.getSelectedRectValue(1));
		assertEquals(30, snapshot.getSelectedRectValue(2));
		assertEquals(40, snapshot.getSelectedRectValue(3));
		assertEquals(3, snapshot.getSelectedAgeMod());

		snapshot.reset(2L, 0);
		assertEquals(-1, snapshot.getSelectedId());
	}

	@Test
	@DisplayName("hit entry lists: add/get/reset and keep allocated content count separate")
	public void testHitEntryListRoundTripAndReset() {
		FrameSnapshot snapshot = new FrameSnapshot();
		snapshot.reset(1L, 0);
		int[] entry = new int[FrameSnapshot.HIT_STRIDE];
		entry[FrameSnapshot.HIT_SOURCE] = 42;
		entry[FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_TARGET] = 43;
		entry[FrameSnapshot.HIT_POLYGON + 7] = 99;
		snapshot.getHitEntries().add(entry);
		assertEquals(1, snapshot.getHitEntries().getCount());
		assertEquals(42, snapshot.getHitEntries().getValue(0, FrameSnapshot.HIT_SOURCE));
		assertEquals(43, snapshot.getHitEntries().getValue(0,
				FrameSnapshot.HIT_NORMAL + FrameSnapshot.HIT_TARGET));
		assertEquals(99, snapshot.getHitEntries().getValue(0, FrameSnapshot.HIT_POLYGON + 7));
		snapshot.getPlatformHitEntries().add(entry);
		snapshot.reset(2L, 0);
		assertEquals(0, snapshot.getHitEntries().getCount());
		assertEquals(0, snapshot.getPlatformHitEntries().getCount());
	}
}
