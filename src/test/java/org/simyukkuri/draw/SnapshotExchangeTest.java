package org.simyukkuri.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

public class SnapshotExchangeTest {

	@Test
	@DisplayName("未公開の間は取得できず、公開後は同じインスタンスが返る")
	public void testPublishAndAcquire() {
		SnapshotExchange exchange = new SnapshotExchange();
		assertNull(exchange.peekPublished());
		assertNull(exchange.acquireLatest());

		FrameSnapshot write = exchange.acquireWriteBuffer();
		assertEquals(0L, write.getSeq());
		assertEquals(0, write.getWorldGeneration());
		exchange.publish(write);

		assertSame(write, exchange.peekPublished());
		FrameSnapshot read = exchange.acquireLatest();
		assertSame(write, read);
		exchange.release(read);
	}

	@Test
	@DisplayName("バッファは 2 面が交互に使われ、連番が増える")
	public void testDoubleBufferAlternation() {
		SnapshotExchange exchange = new SnapshotExchange();
		FrameSnapshot first = exchange.acquireWriteBuffer();
		exchange.publish(first);
		FrameSnapshot second = exchange.acquireWriteBuffer();
		assertNotSame(first, second);
		assertEquals(1L, second.getSeq());
		exchange.publish(second);
		FrameSnapshot third = exchange.acquireWriteBuffer();
		assertSame(first, third);
		assertEquals(2L, third.getSeq());
		exchange.publish(third);
	}

	@Test
	@DisplayName("読み手が使用中のバッファは書き手が避け、解放後に再利用できる")
	public void testInUseBufferIsSkipped() {
		SnapshotExchange exchange = new SnapshotExchange();
		FrameSnapshot first = exchange.acquireWriteBuffer();
		exchange.publish(first);
		FrameSnapshot reading = exchange.acquireLatest();
		assertSame(first, reading);

		FrameSnapshot second = exchange.acquireWriteBuffer();
		exchange.publish(second);

		// 読み手がまだ最初のバッファを使っているため、次の書き込みは見送られる
		assertNull(exchange.acquireWriteBuffer());
		assertEquals(1L, exchange.getPublishSkipCount());
		assertSame(second, exchange.peekPublished());

		exchange.release(reading);
		FrameSnapshot third = exchange.acquireWriteBuffer();
		assertSame(first, third);
		assertEquals(2L, third.getSeq());
		exchange.publish(third);
	}

	@Test
	@DisplayName("世界世代は進められ、次のバッファに刻まれる")
	public void testWorldGenerationStamp() {
		SnapshotExchange exchange = new SnapshotExchange();
		assertEquals(0, exchange.getWorldGeneration());
		exchange.incrementWorldGeneration();
		exchange.incrementWorldGeneration();
		assertEquals(2, exchange.getWorldGeneration());
		FrameSnapshot write = exchange.acquireWriteBuffer();
		assertEquals(2, write.getWorldGeneration());
		exchange.publish(write);
	}
}
