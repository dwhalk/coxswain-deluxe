/*
 * Copyright 2015 Sven Meier
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package svenmeier.coxswain;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import androidx.annotation.UiThread;
import android.util.Log;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import propoid.core.Propoid;
import propoid.db.LookupException;
import propoid.db.Match;
import propoid.db.Order;
import propoid.db.Range;
import propoid.db.Reference;
import propoid.db.Repository;
import propoid.db.Transaction;
import propoid.db.Where;
import propoid.db.aspect.Row;
import propoid.db.cascading.DefaultCascading;
import propoid.util.content.Preference;
import svenmeier.coxswain.gym.Difficulty;
import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Snapshot;
import svenmeier.coxswain.gym.Workout;
import svenmeier.coxswain.io.Export;

import static propoid.db.Where.all;
import static propoid.db.Where.equal;
import static propoid.db.Where.greaterEqual;
import static propoid.db.Where.lessThan;

public class Gym {

    private static Gym instance;

    private Context context;

    private Preference<Boolean> external;

    private Repository repository;

    private List<Listener> listeners = new ArrayList<>();

    /**
     * The last measurement.
     */
    private Measurement measurement = new Measurement();

    /**
     * Watt-seconds rowed so far and the duration they cover, for the average power.
     */
    private long powerSum;

    private int powerDuration;

    /**
     * The selected program.
     */
    public Program program;

	/**
     * Optional pace workout.
     */
    public Workout pace;

	/**
     * The current workout.
     */
    public Workout current;

	/**
     * Progress of current workout.
     */
    public Progress progress;

    /**
     * Scope of {@link #fireChanged(Object)} when the rower connection changed.
     */
    public static final Object CONNECTION = new Object();

    /**
     * Name of the connected rower, {@code null} if none is connected.
     */
    public String connection;

    /**
     * Is a rower connecting right now.
     */
    public boolean connecting;

    private Gym(final Context context) {

        this.context = context;

        repository = new Repository(context, new GymLocator(context), new GymVersioning());

        external = Preference.getBoolean(context, R.string.preference_data_external);
        external.listen(new Preference.OnChangeListener() {
            @Override
            public void onChanged() {
                repository.close();
                repository.open();

                measurement = new Measurement();
                current = null;
                progress = null;

                fireChanged(null);
            }
        });
    }

    void initialize() {
        Diagnostics.log("gym initialize");
        try {
            initializeLogged();
            Diagnostics.log("gym initialized, programs " + getPrograms().count() + ", workouts " + getAllWorkouts().count());
        } catch (RuntimeException | Error ex) {
            Diagnostics.log("gym initialize failed", ex);
            throw ex;
        }
    }

    private void initializeLogged() {
        // programs cascade to their segments
        ((DefaultCascading) repository.cascading).setCascaded(new Program().segments);

        // index workout by start
        Workout workoutIndex = new Workout();
        repository.index(workoutIndex, false, Order.descending(workoutIndex.start));

        // index snapshots by workout
        Snapshot snapshotIndex = new Snapshot();
        repository.index(snapshotIndex, false, Order.ascending(snapshotIndex.workout));
        
        ensurePresets();
    }

    /**
     * Insert each preset that is missing, e.g. on first start or after it was deleted.
     * Programs of the user (with no preset) are never touched.
     */
    private void ensurePresets() {
        Diagnostics.log("ensure presets");
        java.util.Set<String> existing = new java.util.HashSet<>();
        for (Program program : repository.query(new Program()).list()) {
            if (program.preset.get() != null) {
                existing.add(program.preset.get());
            }
        }
        for (Presets.Preset preset : Presets.all()) {
            if (existing.contains(preset.key) == false) {
                Diagnostics.log("insert preset " + preset.key);
                repository.insert(preset.create(context));
            }
        }
    }

    /**
     * The default programs of earlier versions, no longer created since presets replace them.
     */
    @SuppressWarnings("unused")
    private void legacyDefaults() {
        Match<Program> query = repository.query(new Program());
        if (query.count() == 0) {
            repository.insert(Program.meters(String.format(context.getString(R.string.distance_meters), 500), 500, Difficulty.EASY));
            repository.insert(Program.meters(String.format(context.getString(R.string.distance_meters), 1000), 1000, Difficulty.EASY));
            repository.insert(Program.meters(String.format(context.getString(R.string.distance_meters), 2000), 2000, Difficulty.MEDIUM));

            repository.insert(Program.kilocalories(String.format(context.getString(R.string.energy_kilocalories), 200), 200, Difficulty.MEDIUM));

            repository.insert(Program.minutes(String.format(context.getString(R.string.duration_minutes), 5), 5, Difficulty.EASY));
            repository.insert(Program.minutes(String.format(context.getString(R.string.duration_minutes), 10), 10, Difficulty.MEDIUM));

            repository.insert(Program.strokes(String.format(context.getString(R.string.strokes_count), 500), 500, Difficulty.MEDIUM));

            Program program = new Program(context.getString(R.string.program_name_segments));
            program.getSegment(0).setDistance(1000);
            program.addSegment(new Segment(Difficulty.HARD).setDuration(60).setStrokeRate(30));
            program.addSegment(new Segment(Difficulty.EASY).setDistance(1000));
            program.addSegment(new Segment(Difficulty.HARD).setDuration(60).setStrokeRate(30));
            program.addSegment(new Segment(Difficulty.EASY).setDistance(1000));
            program.addSegment(new Segment(Difficulty.HARD).setDuration(60).setStrokeRate(30));
            program.addSegment(new Segment(Difficulty.EASY).setDistance(1000));
            program.addSegment(new Segment(Difficulty.HARD).setDuration(60).setStrokeRate(30));
            program.addSegment(new Segment(Difficulty.EASY).setDistance(1000));
            repository.insert(program);
        }
    }

    /**
     * Compact workouts.
     *
     * @param count maximum count of workouts to compact
     */
    public void compact(int count) {
        int days = Preference.getInt(context, R.string.preference_compact).fallback(180).get();
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.DATE, -days);
        Workout workout = new Workout();
        Snapshot snapshot = new Snapshot();
        Where where =
                Where.all(
                    Where.lessEqual(workout.start, calendar.getTimeInMillis()),
                        Where.is(snapshot.workout, Where.any())
                );
        // personal bests always keep their details, so they can be raced
        java.util.Set<Long> bests = new java.util.HashSet<>();
        for (Program program : getPrograms().list()) {
            Bests.Result best = Bests.of(this, program, Bests.since(context), false);
            if (best.best != null) {
                bests.add(Row.getID(best.best));
            }
        }

        int compacted = 0;
        for (Workout compact : repository.query(workout, where).list(Order.ascending(workout.start))) {
            if (compacted >= count) {
                break;
            }
            if (bests.contains(Row.getID(compact))) {
                continue;
            }
            repository.query(snapshot, Where.equal(snapshot.workout, compact)).delete();
            compacted++;
        }

        repository.vacuum();
    }

    /**
     * Add a listener - has to be called on main thread.
     * 
     * @param listener listener of changes in the gym
     */
    @UiThread
    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public Match<Program> getPrograms() {
        return repository.query(new Program());
    }

    public Program getProgram(Reference<Program> reference) {
        return repository.lookup(reference);
    }

    public <P extends Propoid> P get(Reference<P> reference) {
        return repository.lookup(reference);
    }

    public void add(final String programName, final Workout workout, final List<Snapshot> snapshots) {

        repository.transactional(new Transaction() {
            @Override
            public void doTransactional() {
                Program example = new Program();

                // imported workouts are not evaluated by default
                workout.evaluate.set(false);

                workout.program.set(repository.query(example, equal(example.name, programName)).first());
                repository.merge(workout);

                for (Snapshot snapshot : snapshots) {
                    snapshot.workout.set(workout);

                    repository.merge(snapshot);
                }
            }
        });
    }

    public void mergeProgram(Program program) {
        repository.merge(program);
    }

    public void mergeSegment(Segment segment) {
        repository.merge(segment);
    }

    public Match<Workout> getWorkouts() {
        Workout prototype = new Workout();

        if (program == null) {
            return repository.query(prototype);
        } else if (Row.getID(program) == Row.TRANSIENT) {
            return repository.query(prototype, Where.none());
        } else {
            return repository.query(prototype, Where.equal(prototype.program, program));
        }
    }

    public Match<Workout> getWorkouts(long from, long to) {
        Workout prototype = new Workout();

        // evaluated workouts only
        if (program == null) {
            return repository.query(prototype, all(
                    equal(prototype.evaluate, true),
                    greaterEqual(prototype.start, from),
                    lessThan(prototype.start, to))
            );
        } else if (Row.getID(program) == Row.TRANSIENT) {
            return repository.query(prototype, Where.none());
        } else  {
            return repository.query(prototype, all(
                    equal(prototype.program, program),
                    equal(prototype.evaluate, true),
                    greaterEqual(prototype.start, from),
                    lessThan(prototype.start, to))
            );
        }
    }

    public void delete(Propoid propoid) {
        if (propoid instanceof Workout) {
            // delete all snapshots of workout
            Snapshot prototype = new Snapshot();
            repository.query(prototype, equal(prototype.workout, (Workout) propoid)).delete();
        }

        repository.delete(propoid);

        if (propoid instanceof Program) {
            // keep one program at least
            if (repository.query(propoid).count() == 0) {
                newProgram();
            }
        }
    }

    public void mergeWorkout(Workout workout) {
        repository.merge(workout);
    }

    public void deselect() {
        Diagnostics.log("deselect");
        if (current != null) {
            Export.start(context, current);
        }
        stopRecording();

        if (program != null) {
            this.pace = null;
            this.program = null;

            this.measurement = new Measurement();
            this.current = null;
            this.progress = null;

            fireChanged(null);
        }
    }

    public void select(Program program) {
        Diagnostics.log("select " + (program == null ? null : program.name.get()));
        stopRecording();
        this.pace = null;
        this.paceMode = null;
        this.program = program;

        trackSelected();

        this.measurement = new Measurement();
        this.current = null;
        this.progress = null;

        fireChanged(null);
    }

    public void repeat(Workout pace) {
        Program program;
        try {
            program = pace.program.get();
        } catch (LookupException programAlreadyDeleted) {
            // fall back to challenge
            challenge(pace);
            return;
        }

        stopRecording();
        this.pace = pace;
        this.paceMode = "repeat";
        this.program = program;

        trackSelected();

        this.measurement = new Measurement();
        this.current = null;
        this.progress = null;

        fireChanged(null);
    }

    public void challenge(Workout pace) {
        stopRecording();
        this.pace = pace;
        this.paceMode = "challenge";
        this.program = Program.meters(context.getString(R.string.action_challenge), pace.distance.get(), Difficulty.NONE);

        trackSelected();

        this.measurement = new Measurement();
        this.current = null;
        this.progress = null;

        fireChanged(null);
    }

	/**
     * A new measurement.
     *
     * @param measurement the measurement
     */
    public Event onMeasured(Measurement measurement) {
        Event event = Event.ACKNOWLEDGED;

        this.measurement = measurement;

        sumPower(measurement);

        if (measurement.getPulse() > 0) {
            svenmeier.coxswain.analytics.Analytics.get(context).onPulse(heartSource(), measurement.getPulse());
        }

        svenmeier.coxswain.gym.StrokeCoach coach = svenmeier.coxswain.gym.StrokeCoach.get();
        if (coach != null) {
            if (isStrokeCoach(program)) {
                svenmeier.coxswain.rower.ForceCurve forces = svenmeier.coxswain.rower.ForceCurve.get();
                float[][] curves = forces == null ? null : forces.getCurves();
                coach.onMeasured(measurement, curves == null || curves.length == 0 ? null : curves[0], forces == null ? -1 : forces.getCount());
            } else {
                svenmeier.coxswain.gym.StrokeCoach.set(null);
            }
        }

        if (program != null) {
            // program is selected

            if (measurement.anyTargetValue()) {
                // delay workout creation

                event = analyse(measurement);
            }
        }

        fireChanged(measurement);

        return event;
    }

    private Event analyse(Measurement measurement) {
        Event event = Event.ACKNOWLEDGED;

        if (current == null) {
            current = program.newWorkout();
            current.location.set(getLocation());
            mergeWorkout(current);

            progress = new Progress(program.getSegment(0), new Measurement());

            svenmeier.coxswain.gym.StrokeCoach.set(isStrokeCoach(program) ? new svenmeier.coxswain.gym.StrokeCoach(getStrokeCoachBlock()) : null);

            try {
                recorder = svenmeier.coxswain.analytics.Analytics.get(context).startWorkout(rowInfo());
                recorder.segmentStarted(0, progress.segment, measurement);
            } catch (RuntimeException ex) {
                Diagnostics.log("analytics start failed", ex);
                recorder = null;
            }

            fireChanged(current);

            event = Event.PROGRAM_START;
        }

        int seconds = current.duration.get();
        try {
            current.onMeasured(measurement);
        } catch (IllegalArgumentException ex) {
            Log.d(Coxswain.TAG, "illegal measurement " + ex.getMessage());

            return Event.REJECTED;
        }

        record(measurement);

        seconds = (current.duration.get() - seconds);
        if (seconds > 0) {
            mergeWorkout(current);

            // limit snapshots so this does not take forever
            for (seconds = Math.min(seconds, 10); seconds > 0; seconds--) {
                Snapshot snapshot = new Snapshot(progress == null ? Difficulty.NONE : progress.segment.difficulty.get(), measurement);
                snapshot.workout.set(current);
                repository.insert(snapshot);
            }
        }

        if (progress != null && progress.completion() == 1.0f) {
            Segment next = program.getNextSegment(progress.segment);
            if (next == null) {
                mergeWorkout(current);

                progress = null;

                if (recorder != null) {
                    recorder.segmentCompleted(measurement);
                    recorder.stop(current, true, getAveragePower());
                    recorder = null;
                }

                event = Event.PROGRAM_FINISHED;
            } else {
                progress = new Progress(next, measurement);

                if (recorder != null) {
                    recorder.segmentCompleted(measurement);
                    recorder.segmentStarted(program.getSegments().indexOf(next), next, measurement);
                }

                event = Event.SEGMENT_CHANGED;
            }
        }

        return event;
    }

    public Match<Snapshot> getSnapshots(Workout workout) {
        Snapshot prototype = new Snapshot();

        return repository.query(prototype, equal(prototype.workout, workout));
    }

    public Location getLocation() {
        Location bestLocation = null;

        try {
            LocationManager manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);

			if (manager != null) {
				for (String provider : manager.getProviders(true)) {
					Location location = manager.getLastKnownLocation(provider);
					if (location == null) {
						continue;
					}

					if (bestLocation == null || location.getAccuracy() < bestLocation.getAccuracy()) {
						bestLocation = location;
					}
				}
			}
        } catch (SecurityException ignored) {
        }

        return bestLocation;
    }

    /**
     * The rower connection changed.
     *
     * @param name name of the connected rower or {@code null}
     * @param connecting is a rower still connecting
     */
    public void setConnection(String name, boolean connecting) {
        Diagnostics.log("connection " + name + (connecting ? " (connecting)" : ""));
        this.connection = name;
        this.connecting = connecting;

        try {
            svenmeier.coxswain.analytics.Analytics.get(context).onRowerConnection(name, connecting, connectionType);
        } catch (RuntimeException ex) {
            Diagnostics.log("analytics connection failed", ex);
        }

        fireChanged(CONNECTION);
    }

    /**
     * All workouts, independent from the selected program.
     */
    public Match<Workout> getAllWorkouts() {
        return repository.query(new Workout());
    }

    /**
     * All workouts of a program, independent from the selected program.
     */
    public Match<Workout> getWorkouts(Program program) {
        Workout prototype = new Workout();

        return repository.query(prototype, Where.equal(prototype.program, program));
    }

    /**
     * Get the program to row freely, without target.
     */
    public Program getFreeRow() {
        Program prototype = new Program();
        Program program = repository.query(prototype, Where.equal(prototype.preset, Presets.FREE_ROW)).first();
        if (program == null) {
            program = Presets.get(Presets.FREE_ROW).create(context);
            repository.insert(program);
        }
        return program;
    }

    /**
     * Get the program to row with the stroke coach.
     */
    public Program getStrokeCoach() {
        Program prototype = new Program();
        Program program = repository.query(prototype, Where.equal(prototype.preset, Presets.STROKE_COACH)).first();
        if (program == null) {
            program = Presets.get(Presets.STROKE_COACH).create(context);
            repository.insert(program);
        }
        return program;
    }

    /**
     * Is the program the stroke coach.
     */
    public static boolean isStrokeCoach(Program program) {
        return program != null && Presets.STROKE_COACH.equals(program.preset.get());
    }

    /**
     * Strokes per block of the stroke coach, as chosen before the row.
     */
    public int getStrokeCoachBlock() {
        return propoid.util.content.Preference.getInt(context, R.string.preference_stroke_coach_block).fallback(svenmeier.coxswain.gym.StrokeCoach.DEFAULT_BLOCK).get();
    }

    /**
     * Race a previous workout of a program, i.e. use it as pace boat.
     */
    public void race(Program program, Workout best) {
        Diagnostics.log("race " + (program == null ? null : program.name.get()));
        stopRecording();
        this.pace = best;
        this.paceMode = best == null ? null : "repeat";
        this.program = program;

        trackSelected();

        this.measurement = new Measurement();
        this.current = null;
        this.progress = null;

        fireChanged(null);
    }

    /**
     * The last measurement.
     */
    private void sumPower(Measurement measurement) {
        int duration = measurement.getDuration();
        if (duration < powerDuration) {
            // a new workout
            powerSum = 0;
            powerDuration = 0;
        }
        if (duration > powerDuration) {
            powerSum += (long) measurement.getPower() * (duration - powerDuration);
            powerDuration = duration;
        }
    }

    /**
     * Average power in watts over the duration of the current workout.
     */
    public int getAveragePower() {
        return powerDuration == 0 ? 0 : (int) (powerSum / powerDuration);
    }

    public Context getContext() {
        return context;
    }

    public Measurement getMeasurement() {
        return measurement;
    }

    public Program newProgram() {
        Program program = new Program(context.getString(R.string.program_name_new));
        mergeProgram(program);
        svenmeier.coxswain.analytics.Analytics.get(context).track("Program Created", svenmeier.coxswain.analytics.Analytics.props("program_type", "custom", "segment_count", program.getSegmentsCount()));
        return program;
    }

    public Program duplicateProgram(final Program original) {

        final Program duplicate = new Program(context.getString(R.string.program_name_new));

        repository.transactional(new Transaction() {
            @Override
            public void doTransactional() {
                duplicate.getSegments().clear();

                for (Segment segment : original.getSegments()) {
                    duplicate.addSegment(segment.duplicate());
                }

                repository.merge(duplicate);
            }
        });
        svenmeier.coxswain.analytics.Analytics.get(context).track("Program Created", svenmeier.coxswain.analytics.Analytics.props("program_type", "duplicate", "segment_count", duplicate.getSegmentsCount()));
        return duplicate;
    }

    public class Progress {

        public final Segment segment;

        /**
         * Measurement of start of segment
         */
        private final Measurement startMeasurement;

        Progress(Segment segment, Measurement measurement) {
            this.segment = segment;

            this.startMeasurement = new Measurement(measurement);
        }

        public float completion() {
            float target = segment.getTarget();
            if (target <= 0) {
                // no target, e.g. a free row: never completes by itself
                return 0f;
            }
            float achieved = achieved();

            return Math.min(achieved / target, 1.0f);
        }

        public int achieved() {
            return achieved(measurement) - achieved(startMeasurement);
        }

        private int achieved(Measurement measurement) {
            if (segment.distance.get() > 0) {
                return measurement.getDistance();
            } else if (segment.strokes.get() > 0) {
                return measurement.getStrokes();
            } else if (segment.energy.get() > 0) {
                return measurement.getEnergy();
            } else if (segment.duration.get() > 0){
                return measurement.getDuration();
            }
            return 0;
        }

        public boolean inLimit() {
            if (measurement.getSpeed() < progress.segment.speed.get()) {
                return false;
            } else if (measurement.getPulse() < progress.segment.pulse.get()) {
                return false;
            } else if (measurement.getStrokeRate() < progress.segment.strokeRate.get()) {
                return false;
			} else if (measurement.getPower() < progress.segment.power.get()) {
				return false;
            }

            return true;
        }

        public String describeTarget() {
            String target = "";

            if (segment.distance.get() > 0) {
                target = String.format(context.getString(R.string.distance_meters), segment.distance.get());
            } else if (segment.strokes.get() > 0) {
                target = String.format(context.getString(R.string.strokes_count), segment.strokes.get());
            } else if (segment.energy.get() > 0) {
                target = String.format(context.getString(R.string.energy_kilocalories), segment.energy.get());
            } else {
                int seconds = segment.duration.get();
                if (seconds > 0) {
                    if (seconds < 60) {
                        target = String.format(context.getString(R.string.duration_seconds), seconds);
                    } else {
                        target = String.format(context.getString(R.string.duration_minutes), Math.round(seconds / 60f));
                    }
                }
            }
            return target;
        }

        public String describeLimit() {
            String limit = "";

            if (segment.strokeRate.get() > 0) {
                limit = String.format(context.getString(R.string.strokeRate_strokesPerMinute), segment.strokeRate.get());
            } else if (segment.speed.get() > 0) {
                limit = String.format(context.getString(R.string.speed_metersPerSecond), segment.speed.get() / 100f);
            } else if (segment.pulse.get() > 0){
                limit = String.format(context.getString(R.string.pulse_beatsPerMinute), segment.pulse.get());
            } else if (segment.power.get() > 0){
                limit = String.format(context.getString(R.string.power_watts), segment.power.get());
            }

            return limit;
        }

        /**
         * The limit as spoken, a speed as split per 500 m.
         */
        public String describeLimitSpoken() {
            if (segment.strokeRate.get() <= 0 && segment.speed.get() > 0) {
                int split = Math.round(50000f / segment.speed.get());
                return context.getString(R.string.speed_split_spoken, split / 60, split % 60);
            }
            return describeLimit();
        }

        /**
         * The segment as spoken when it starts.
         */
        public String describeSpoken() {
            StringBuilder description = new StringBuilder();

            description.append(describeTarget());

            String limit = describeLimitSpoken();
            if (limit.isEmpty() == false) {
                if (description.length() > 0) {
                    description.append(", ");
                }
                description.append(limit);
            }

            return description.toString();
        }

        public String describe() {
            StringBuilder description = new StringBuilder();

            description.append(describeTarget());

            String limit = describeLimit();
            if (limit.isEmpty() == false) {
                description.append(", ");
                description.append(limit);
            }

            return description.toString();
        }
    }

    private void fireChanged(Object scope) {
        // copy, so listeners can remove themselves
        for (Listener listener : new ArrayList<>(listeners)) {
            listener.changed(scope);
        }
    }

    /**
     * Is a workout running, so the data must not be replaced.
     */
    public boolean isBusy() {
        return current != null;
    }

    /**
     * Write a backup of all data - may be called on a background thread.
     */
    public Backup.Info backup(java.io.OutputStream out) throws java.io.IOException {
        synchronized (backupLock) {
            return Backup.write(context, repository, out);
        }
    }

    /**
     * Read and check a backup - may be called on a background thread.
     */
    public Backup.Restore readBackup(java.io.InputStream in) throws java.io.IOException {
        return Backup.read(context, in, GymVersioning.VERSION);
    }

    /**
     * Keep the current data for an undo and stage the backup - may be called on a background
     * thread.
     */
    public java.io.File prepareRestore(Backup.Restore restore) throws java.io.IOException {
        synchronized (backupLock) {
            java.io.File safety = Backup.safety(context);
            safety.getParentFile().mkdirs();
            java.io.File temp = new java.io.File(safety.getPath() + ".tmp");
            java.io.FileOutputStream out = new java.io.FileOutputStream(temp);
            try {
                Backup.write(context, repository, out);
            } finally {
                out.close();
            }
            // the old safety copy is only replaced once the new one is complete
            if (!temp.renameTo(safety)) {
                temp.delete();
                throw new java.io.IOException("safety copy failed");
            }

            return Backup.stage(repository, restore);
        }
    }

    /**
     * Replace all data with the prepared backup - has to be called on the main thread.
     */
    @UiThread
    public void restore(Backup.Restore restore, java.io.File staged) throws java.io.IOException {
        Diagnostics.log("restore " + restore.info.workouts + " workouts, " + restore.info.programs + " programs");
        synchronized (backupLock) {
            this.pace = null;
            this.program = null;
            this.measurement = new Measurement();
            this.current = null;
            this.progress = null;

            Backup.swap(repository, staged);

            svenmeier.coxswain.analytics.Analytics analytics = svenmeier.coxswain.analytics.Analytics.get(context);
            analytics.muteSettings(true);
            try {
                Backup.restorePreferences(context, restore);
            } finally {
                analytics.muteSettings(false);
            }
            analytics.reloadIdentity();

            initializeLogged();
        }
        Backup.discard(context);

        fireChanged(null);
    }

    private final Object backupLock = new Object();

    /**
     * How the rower is connected: usb, bluetooth or mock.
     */
    public String connectionType = "usb";

    /**
     * How the pace boat was chosen: repeat, challenge or {@code null}.
     */
    private String paceMode;

    private svenmeier.coxswain.analytics.RowRecorder recorder;

    private void record(Measurement measurement) {
        if (recorder == null) {
            return;
        }
        try {
            svenmeier.coxswain.rower.ForceCurve forces = svenmeier.coxswain.rower.ForceCurve.get();
            float[][] curves = forces == null ? null : forces.getCurves();
            recorder.onMeasured(measurement, progress == null ? null : progress.segment,
                    svenmeier.coxswain.gym.StrokeCoach.get(),
                    curves == null || curves.length == 0 ? null : curves[0],
                    forces == null ? -1 : forces.getCount());
        } catch (RuntimeException ex) {
            Diagnostics.log("analytics stroke failed", ex);
        }
    }

    private void stopRecording() {
        if (recorder != null) {
            try {
                recorder.stop(current, progress == null, getAveragePower());
            } catch (RuntimeException ex) {
                Diagnostics.log("analytics stop failed", ex);
            }
            recorder = null;
        }
    }

    /**
     * What kind of workout the selected program makes.
     */
    String workoutType() {
        if (program == null) {
            return null;
        }
        if (paceMode != null) {
            return paceMode;
        }
        String preset = program.preset.get();
        if (Presets.FREE_ROW.equals(preset)) {
            return "just_row";
        } else if (Presets.STROKE_COACH.equals(preset)) {
            return "stroke_coach";
        } else if (preset != null) {
            return "preset";
        }
        try {
            if (propoid.db.aspect.Row.getID(program) != propoid.db.aspect.Row.TRANSIENT
                    && new svenmeier.coxswain.coach.Coach(context).getPlanProgramIds().contains(propoid.db.aspect.Row.getID(program))) {
                return "claude";
            }
        } catch (RuntimeException ignore) {
        }
        return "custom";
    }

    private svenmeier.coxswain.analytics.RowRecorder.Info rowInfo() {
        svenmeier.coxswain.analytics.RowRecorder.Info info = new svenmeier.coxswain.analytics.RowRecorder.Info();
        info.workoutType = workoutType();
        info.programName = program.name.get();
        info.programPreset = program.preset.get();
        info.segmentCount = program.getSegmentsCount();
        info.openEnded = program.isOpen();
        info.source = "bluetooth".equals(connectionType) ? "bluetooth" : ("mock".equals(connectionType) ? "mock" : "s4_usb");
        return info;
    }

    private void trackSelected() {
        if (program == null) {
            return;
        }
        try {
            String type = workoutType();
            String programType = "preset".equals(type) || "just_row".equals(type) || "stroke_coach".equals(type) ? "preset" : ("claude".equals(type) ? "claude" : "custom");
            svenmeier.coxswain.analytics.Analytics analytics = svenmeier.coxswain.analytics.Analytics.get(context);
            if (paceMode != null) {
                analytics.track("Workout Repeated", svenmeier.coxswain.analytics.Analytics.props("program_name", program.name.get(), "mode", paceMode));
            }
            analytics.track("Program Selected", svenmeier.coxswain.analytics.Analytics.props(
                    "program_name", program.name.get(),
                    "program_type", programType,
                    "program_preset", program.preset.get(),
                    "segment_count", program.getSegmentsCount()));
        } catch (RuntimeException ex) {
            Diagnostics.log("analytics select failed", ex);
        }
    }

    /**
     * Where the pulse comes from, as named in the tracking plan.
     */
    private String heartSource() {
        String sensor = Preference.getString(context, R.string.preference_hardware_heart_sensor).get();
        if (sensor == null || sensor.endsWith(".Heart")) {
            return "rower";
        } else if (sensor.contains("Bluetooth")) {
            return "bluetooth";
        } else if (sensor.contains("Ant")) {
            return "ant";
        }
        return "sensors";
    }

    /**
     * Get the singelton Gym - has to be called on the main thread.
     */
    @UiThread
    public synchronized static Gym instance(Context context) {
        if (instance == null) {
            instance = new Gym(context.getApplicationContext());

            new Thread(new Runnable() {
                @Override
                public void run() {
                    instance.initialize();
                }
            }).start();
        }

        return instance;
    }

    public interface Listener {
        void changed(Object scope);
    }
}
