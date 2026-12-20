package svenmeier.coxswain;

import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import propoid.db.Repository;
import propoid.db.cascading.DefaultCascading;
import propoid.db.locator.FileLocator;
import svenmeier.coxswain.gym.Difficulty;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Snapshot;
import svenmeier.coxswain.gym.Workout;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static propoid.db.Where.equal;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class BackupTest {

	private Context context;

	private File file;

	private Repository repository;

	@Before
	public void setUp() throws IOException {
		context = ApplicationProvider.getApplicationContext();

		file = File.createTempFile("gym", ".db");
		file.delete();

		repository = open(file);
	}

	@After
	public void tearDown() {
		repository.close();
		file.delete();
	}

	private Repository open(File file) {
		Repository repository = new Repository(context, new FileLocator(file), new GymVersioning());
		((DefaultCascading) repository.cascading).setCascaded(new Program().segments);
		return repository;
	}

	private Program program(String name, int segments) {
		Program program = new Program(name);
		for (int s = 1; s < segments; s++) {
			program.addSegment(new Segment(Difficulty.HARD).setDuration(60 * s).setStrokeRate(20 + s));
		}
		repository.insert(program);
		return program;
	}

	private Workout workout(Program program, int distance, int snapshots) {
		Workout workout = new Workout(program);
		workout.distance.set(distance);
		workout.duration.set(distance / 4);
		workout.strokes.set(distance / 10);
		workout.energy.set(distance / 20);
		repository.insert(workout);

		for (int s = 0; s < snapshots; s++) {
			Snapshot snapshot = new Snapshot();
			snapshot.workout.set(workout);
			snapshot.distance.set(s * 4);
			snapshot.speed.set(400 + s);
			snapshot.strokeRate.set(24);
			snapshot.power.set(150 + s);
			repository.insert(snapshot);
		}
		return workout;
	}

	private byte[] backup() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		Backup.write(context, repository, out);
		return out.toByteArray();
	}

	private Backup.Restore read(byte[] bytes) throws IOException {
		return Backup.read(context, new ByteArrayInputStream(bytes), GymVersioning.VERSION);
	}

	private void restore(Backup.Restore restore) throws IOException {
		File staged = Backup.stage(repository, restore);
		Backup.swap(repository, staged);
		Backup.restorePreferences(context, restore);
	}

	private Program find(String name) {
		Program example = new Program();
		return repository.query(example, equal(example.name, name)).first();
	}

	@Test
	public void restoresEverything() throws IOException {
		Program pyramid = program("Pyramid", 3);
		Workout first = workout(pyramid, 2000, 50);
		workout(pyramid, 5000, 120);
		PreferenceManager.getDefaultSharedPreferences(context).edit()
				.putString("preference_profile_weight", "82")
				.putBoolean("preference_audio_coach", true)
				.putInt("preference_split_distance", 500)
				.putBoolean("preference_data_external", false)
				.commit();

		byte[] bytes = backup();

		// things change after the backup
		repository.delete(first);
		program("Other", 1);
		PreferenceManager.getDefaultSharedPreferences(context).edit()
				.putString("preference_profile_weight", "90")
				.putBoolean("preference_audio_coach", false)
				.putBoolean("preference_data_external", true)
				.commit();
		assertEquals(1, repository.query(new Workout()).count());

		Backup.Restore restore = read(bytes);
		assertEquals(2, restore.info.workouts);
		assertEquals(1, restore.info.programs);
		assertTrue(restore.info.created > 0);

		restore(restore);

		List<Workout> workouts = repository.query(new Workout()).list();
		assertEquals(2, workouts.size());
		int distance = 0;
		for (Workout workout : workouts) {
			distance += workout.distance.get();
			assertEquals("Pyramid", workout.program.get().name.get());
		}
		assertEquals(7000, distance);
		assertEquals(170, repository.query(new Snapshot()).count());

		assertNull(find("Other"));
		Program restored = find("Pyramid");
		assertEquals(3, restored.getSegmentsCount());
		assertEquals(Integer.valueOf(22), restored.getSegment(2).strokeRate.get());

		assertEquals("82", PreferenceManager.getDefaultSharedPreferences(context).getString("preference_profile_weight", null));
		assertTrue(PreferenceManager.getDefaultSharedPreferences(context).getBoolean("preference_audio_coach", false));
		assertEquals(500, PreferenceManager.getDefaultSharedPreferences(context).getInt("preference_split_distance", 0));
		// the location of the database belongs to this device
		assertTrue(PreferenceManager.getDefaultSharedPreferences(context).getBoolean("preference_data_external", false));

		// still usable afterwards
		workout(restored, 1000, 5);
		assertEquals(3, repository.query(new Workout()).count());
	}

	@Test
	public void tokenStaysOutOfBackups() throws IOException {
		program("Steady", 1);
		PreferenceManager.getDefaultSharedPreferences(context).edit()
				.putString("preference_analytics_upload_token", "secret-token")
				.putString("preference_analytics_upload_url", "https://collector.example")
				.commit();

		byte[] bytes = backup();
		Backup.Restore restore = read(bytes);
		assertFalse(restore.preferences.has("preference_analytics_upload_token"));
		assertTrue(restore.preferences.has("preference_analytics_upload_url"));

		// restoring keeps this phone's token
		PreferenceManager.getDefaultSharedPreferences(context).edit()
				.putString("preference_analytics_upload_token", "new-token")
				.commit();
		restore(restore);
		assertEquals("new-token", PreferenceManager.getDefaultSharedPreferences(context).getString("preference_analytics_upload_token", null));
	}

	@Test
	public void restoredDataSurvivesReopening() throws IOException {
		Program program = program("Steady", 1);
		workout(program, 3000, 30);
		byte[] bytes = backup();

		repository.delete(repository.query(new Workout()).first());
		restore(read(bytes));

		repository.close();
		repository = open(file);

		assertEquals(1, repository.query(new Workout()).count());
		assertEquals(30, repository.query(new Snapshot()).count());
		assertNotNull(find("Steady"));
	}

	@Test
	public void writeAheadLog() throws IOException {
		repository.getDatabase().enableWriteAheadLogging();

		Program program = program("Wal", 2);
		workout(program, 1500, 40);

		byte[] bytes = backup();

		repository.delete(repository.query(new Workout()).first());

		restore(read(bytes));

		assertEquals(1, repository.query(new Workout()).count());
		assertEquals(40, repository.query(new Snapshot()).count());
	}

	@Test
	public void emptyBackup() throws IOException {
		byte[] bytes = backup();

		program("Later", 1);

		Backup.Restore restore = read(bytes);
		assertEquals(0, restore.info.workouts);
		assertEquals(0, restore.info.programs);

		restore(restore);
		assertEquals(0, repository.query(new Program()).count());
	}

	@Test
	public void rejectsGarbage() throws IOException {
		Program program = program("Keep", 1);
		workout(program, 1000, 10);

		byte[] random = new byte[4096];
		new Random(1).nextBytes(random);
		rejects(random, R.string.restore_invalid);

		rejects(new byte[0], R.string.restore_invalid);

		rejects(zip(Backup.DATABASE, "not a database at all, just some text".getBytes("UTF-8")), R.string.restore_invalid);

		rejects(zip("something.txt", "hello".getBytes("UTF-8")), R.string.restore_invalid);

		// a database, but not one of the app
		File other = File.createTempFile("other", ".db");
		other.delete();
		android.database.sqlite.SQLiteDatabase db = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(other, null);
		db.execSQL("CREATE TABLE Foo (a INTEGER)");
		db.close();
		rejects(zip(Backup.DATABASE, readAll(other)), R.string.restore_invalid);
		other.delete();

		// nothing was touched
		assertEquals(1, repository.query(new Workout()).count());
		assertEquals(10, repository.query(new Snapshot()).count());
	}

	@Test
	public void rejectsTruncated() throws IOException {
		Program program = program("Big", 1);
		workout(program, 10000, 500);

		byte[] bytes = backup();
		byte[] truncated = new byte[bytes.length / 2];
		System.arraycopy(bytes, 0, truncated, 0, truncated.length);

		try {
			read(truncated);
			fail();
		} catch (IOException expected) {
		}

		assertEquals(1, repository.query(new Workout()).count());
	}

	@Test
	public void rejectsNewer() throws IOException {
		program("Future", 1);

		byte[] bytes = backup();

		try {
			Backup.read(context, new ByteArrayInputStream(bytes), 0);
			fail();
		} catch (Backup.BackupException ex) {
			assertEquals(R.string.restore_newer, ex.reason);
		}
	}

	@Test
	public void gymKeepsSafetyCopyForUndo() throws Exception {
		// a fresh gym on this test's files
		java.lang.reflect.Field field = Gym.class.getDeclaredField("instance");
		field.setAccessible(true);
		field.set(null, null);
		Gym gym = Gym.instance(context);
		// wait for the initialization with presets
		for (int i = 0; i < 100 && gym.getPrograms().count() < svenmeier.coxswain.gym.Presets.all().size(); i++) {
			Thread.sleep(50);
		}
		Thread.sleep(200);
		long presets = gym.getPrograms().count();

		Workout workout = new Workout();
		workout.start.set(1000L);
		workout.distance.set(2000);
		List<Snapshot> snapshots = new ArrayList<>();
		snapshots.add(new Snapshot());
		gym.add("none", workout, snapshots);
		assertEquals(1, gym.getAllWorkouts().count());

		ByteArrayOutputStream out = new ByteArrayOutputStream();
		gym.backup(out);

		Workout second = new Workout();
		second.start.set(2000L);
		second.distance.set(3000);
		gym.add("none", second, new ArrayList<Snapshot>());
		Workout third = new Workout();
		third.start.set(3000L);
		third.distance.set(4000);
		gym.add("none", third, new ArrayList<Snapshot>());
		assertEquals(3, gym.getAllWorkouts().count());

		Backup.Restore restore = gym.readBackup(new ByteArrayInputStream(out.toByteArray()));
		gym.restore(restore, gym.prepareRestore(restore));

		assertEquals(1, gym.getAllWorkouts().count());
		// presets are neither lost nor duplicated
		assertEquals(presets, gym.getPrograms().count());

		File safety = Backup.safety(context);
		assertTrue(safety.exists());

		// undo brings back the three workouts
		FileInputStream in = new FileInputStream(safety);
		Backup.Restore undo;
		try {
			undo = gym.readBackup(in);
		} finally {
			in.close();
		}
		assertEquals(3, undo.info.workouts);
		gym.restore(undo, gym.prepareRestore(undo));

		assertEquals(3, gym.getAllWorkouts().count());
		assertEquals(presets, gym.getPrograms().count());
		assertFalse(undo.database.exists());
	}

	private void rejects(byte[] bytes, int reason) {
		try {
			read(bytes);
			fail();
		} catch (Backup.BackupException ex) {
			assertEquals(reason, ex.reason);
		} catch (IOException ex) {
			// unreadable zip
		}
	}

	private byte[] zip(String name, byte[] content) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ZipOutputStream zip = new ZipOutputStream(out);
		zip.putNextEntry(new ZipEntry(name));
		zip.write(content);
		zip.closeEntry();
		zip.close();
		return out.toByteArray();
	}

	private byte[] readAll(File file) throws IOException {
		FileInputStream in = new FileInputStream(file);
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buffer = new byte[4096];
			int read;
			while ((read = in.read(buffer)) >= 0) {
				out.write(buffer, 0, read);
			}
			return out.toByteArray();
		} finally {
			in.close();
		}
	}
}
