package lucee.runtime.reflection.storage;

import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import lucee.runtime.type.Collection.Key;
import lucee.runtime.type.KeyImpl;

/**
 * Hammers a fresh, empty SoftMethodStorage from many threads at once (QX-60689). On unpatched Lucee
 * 4.5.3.049 two threads can corrupt the underlying ReferenceMap so that a later get() never returns; the
 * stuck thread stays RUNNABLE inside AbstractHashedMap.getEntry. The race is per instance, so every
 * iteration uses a new instance instead of a new JVM.
 *
 * Also runnable standalone: java SoftMethodStorageRace [iterations] [threads] [timeoutSeconds]
 */
public class SoftMethodStorageRace {

	private static final Key[] NAMES = { KeyImpl.init("toString"), KeyImpl.init("get"), KeyImpl.init("size"), KeyImpl.init("add"),
			KeyImpl.init("equals"), KeyImpl.init("hashCode"), KeyImpl.init("getClass") };

	/** Public JDK classes, so the cache has plenty of not-yet-stored classes to fill. */
	public static List<Class<?>> candidateClasses(int max) throws Exception {
		List<Class<?>> classes = new ArrayList<>();
		FileSystem jrt = FileSystems.getFileSystem(URI.create("jrt:/"));
		try (Stream<Path> paths = Files.walk(jrt.getPath("/modules/java.base/java"))) {
			for (Path p : (Iterable<Path>) paths::iterator) {
				String n = p.toString();
				if (!n.endsWith(".class") || n.contains("module-info")) continue;
				String cn = n.substring("/modules/java.base/".length(), n.length() - 6).replace('/', '.');
				try {
					Class<?> c = Class.forName(cn, false, null);
					if (java.lang.reflect.Modifier.isPublic(c.getModifiers())) classes.add(c);
				}
				catch (Throwable t) {
					// not loadable here, skip
				}
				if (classes.size() >= max) break;
			}
		}
		return classes;
	}

	/** @return true if every thread finished within the timeout, false if the storage hung */
	public static boolean iterate(List<Class<?>> classes, int threads, long timeoutMillis) throws Exception {
		SoftMethodStorage storage = new SoftMethodStorage();
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(threads);
		AtomicInteger failures = new AtomicInteger();
		for (int t = 0; t < threads; t++) {
			final int offset = t * 7;
			Thread th = new Thread(() -> {
				try {
					start.await();
					for (int i = 0; i < classes.size(); i++) {
						Class<?> c = classes.get((i + offset) % classes.size());
						for (Key name: NAMES) {
							Method[] ms = storage.getMethods(c, name, 0);
							if (ms != null) for (Method m: ms) if (!m.getName().equals(name.getString())) failures.incrementAndGet();
						}
					}
				}
				catch (Throwable e) {
					failures.incrementAndGet();
				}
				finally {
					done.countDown();
				}
			}, "race-" + t);
			th.setDaemon(true); // a hung thread can't be interrupted, don't keep the JVM alive for it
			th.start();
		}
		start.countDown();
		boolean finished = done.await(timeoutMillis, TimeUnit.MILLISECONDS);
		if (failures.get() > 0) throw new AssertionError(failures.get() + " lookups returned wrong methods or threw");
		return finished;
	}

	public static void main(String[] args) throws Exception {
		int iterations = args.length > 0 ? Integer.parseInt(args[0]) : 200;
		int threads = args.length > 1 ? Integer.parseInt(args[1]) : 48;
		long timeout = (args.length > 2 ? Long.parseLong(args[2]) : 20) * 1000;
		List<Class<?>> classes = candidateClasses(600);
		int hangs = 0;
		for (int i = 0; i < iterations; i++) {
			if (!iterate(classes, threads, timeout)) {
				hangs++;
				System.out.println("iteration " + i + ": HUNG");
			}
		}
		System.out.println("classes=" + classes.size() + " threads=" + threads + " iterations=" + iterations + " hangs=" + hangs);
		System.exit(hangs == 0 ? 0 : 1);
	}
}
