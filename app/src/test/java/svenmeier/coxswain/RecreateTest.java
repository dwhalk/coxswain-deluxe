package svenmeier.coxswain;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertNull;

/**
 * Screens survive being recreated, e.g. after a rotation or a theme change, with their lists loaded.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class RecreateTest {

	private void settle() throws InterruptedException {
		// loaders run on background threads
		for (int i = 0; i < 20; i++) {
			Thread.sleep(50);
			ShadowLooper.idleMainLooper();
		}
	}

	@Test
	public void homeRecreated() throws Exception {
		final AtomicReference<Throwable> crash = new AtomicReference<>();
		Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
		try {
			ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
			settle();

			// leave and come back, then recreate: the loaders hand their results again
			controller.pause().stop();
			settle();
			controller.restart().start().resume();
			settle();
			controller.recreate();
			settle();
			controller.recreate();
			settle();
		} catch (Throwable t) {
			crash.set(t);
		} finally {
			Thread.setDefaultUncaughtExceptionHandler(previous);
		}
		assertNull(String.valueOf(crash.get()), crash.get());
	}

	@Test
	public void everyTabRecreated() throws Exception {
		Throwable crash = null;
		try {
			ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
			settle();

			// every tab loads its lists, then all of them are recreated
			for (int tab : new int[]{R.id.nav_history, R.id.nav_stats, R.id.nav_profile, R.id.nav_home}) {
				com.google.android.material.bottomnavigation.BottomNavigationView navigation = controller.get().findViewById(R.id.main_nav);
				navigation.setSelectedItemId(tab);
				settle();
			}
			controller.recreate();
			settle();

			com.google.android.material.bottomnavigation.BottomNavigationView navigation = controller.get().findViewById(R.id.main_nav);
			navigation.setSelectedItemId(R.id.nav_stats);
			settle();
			controller.recreate();
			settle();
		} catch (Throwable t) {
			crash = t;
		}
		assertNull(String.valueOf(crash), crash);
	}
}
