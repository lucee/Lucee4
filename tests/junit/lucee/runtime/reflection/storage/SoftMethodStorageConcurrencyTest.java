package lucee.runtime.reflection.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** QX-60689: concurrent first-time lookups must never wedge the shared method cache. */
public class SoftMethodStorageConcurrencyTest {

	@Test
	public void concurrentFillNeverHangs() throws Exception {
		List<Class<?>> classes = SoftMethodStorageRace.candidateClasses(600);
		assertTrue(classes.size() > 100, "need a meaningful number of classes, got " + classes.size());
		int hangs = 0;
		for (int i = 0; i < 100; i++) {
			if (!SoftMethodStorageRace.iterate(classes, 48, 20_000)) hangs++;
		}
		assertEquals(0, hangs, "SoftMethodStorage hung in " + hangs + " of 100 concurrent fills");
	}
}
