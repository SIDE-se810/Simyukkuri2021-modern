package org.simyukkuri.draw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.concurrent.atomic.AtomicBoolean;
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
	@DisplayName("取得直後に publish が割り込んでも、書き手が掴んだバッファを読み手は掴まない")
	public void testAcquireLatestRetriesWhenPublishInterleaves() {
		final SnapshotExchange exchange = new SnapshotExchange();
		FrameSnapshot first = exchange.acquireWriteBuffer();
		exchange.publish(first);

		// 読み手が参照を取った直後 (使用中フラグを立てる前) に、書き手が
		// 次の面を公開し、さらに次の書き込みで読み手が取った面を取りに
		// いく割り込みを、フックで決定的に再現する
		final FrameSnapshot[] writerBuffer = new FrameSnapshot[1];
		final AtomicBoolean interleaved = new AtomicBoolean(false);
		exchange.setAfterPublishedReadHook(new Runnable() {
			@Override
			public void run() {
				if (interleaved.compareAndSet(false, true)) {
					FrameSnapshot second = exchange.acquireWriteBuffer();
					exchange.publish(second);
					writerBuffer[0] = exchange.acquireWriteBuffer();
				}
			}
		});

		FrameSnapshot reading = exchange.acquireLatest();

		// 読み手は割り込み後に公開された最新の面を持ち、書き手が書き込み
		// 対象として掴んだバッファとは別物でなければならない
		assertNotSame(first, reading);
		assertSame(exchange.peekPublished(), reading);
		assertNotSame(writerBuffer[0], reading);

		// 書き手が保持中の面を公開すると、次の書き込み対象は読み手が
		// 使用中の面になるため、書き込みは見送られる
		exchange.publish(writerBuffer[0]);
		assertNull(exchange.acquireWriteBuffer());
		assertEquals(1L, exchange.getPublishSkipCount());

		exchange.release(reading);
		FrameSnapshot third = exchange.acquireWriteBuffer();
		assertSame(reading, third);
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
