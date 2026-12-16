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
package svenmeier.coxswain.motivator;

import android.content.Context;
import android.media.AudioManager;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import propoid.util.content.Preference;
import svenmeier.coxswain.Event;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.R;
import svenmeier.coxswain.gym.Difficulty;
import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.gym.Workout;
import svenmeier.coxswain.gym.Snapshot;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Presets;
import svenmeier.coxswain.gym.Program;

/**
 */
public class DefaultMotivator implements Motivator, TextToSpeech.OnInitListener, AudioManager.OnAudioFocusChangeListener {

    /**
     * Seconds before limit is repeated.
     */
    public static final int LIMIT_LATENCY = 20;

    private final Context context;

    private Gym gym;

    private TextToSpeech speech;

    private AudioManager audio;

    private boolean initialized;

    private int spoken = 0;

    private Event pending;

    private final Preference<Boolean> coachPreference;

    private List<Analyser> analysers = new ArrayList<>();

    public DefaultMotivator(Context context) {
        this.context = context;

        this.gym = Gym.instance(context);

        this.coachPreference = Preference.getBoolean(context, R.string.preference_audio_coach).fallback(true);

        speech = new TextToSpeech(context, this);
        speech.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
            }

            @Override
            public void onDone(String utteranceId) {
                finished();
            }

            @Override
            public void onError(String utteranceId) {
                svenmeier.coxswain.Diagnostics.log("speech error " + utteranceId);
                finished();
            }

            @Override
            public void onError(String utteranceId, int errorCode) {
                svenmeier.coxswain.Diagnostics.log("speech error " + utteranceId + " " + errorCode);
                finished();
            }

            @Override
            public void onStop(String utteranceId, boolean interrupted) {
                finished();
            }
        });

        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);

        analysers.add(new Finish());
        analysers.add(new Change());
        analysers.add(new Limit());
        analysers.add(new Coaching());
    }

    @Override
    public void onEvent(Event event, Measurement measurement, Gym.Progress progress) {
        if (event != Event.ACKNOWLEDGED) {
            svenmeier.coxswain.Diagnostics.log("motivator " + event + (initialized ? "" : " before speech is ready"));
        }

        if (initialized == false) {
            if (this.pending == null || event != Event.ACKNOWLEDGED) {
                // keep important event
                this.pending = event;
            }
            return;
        } else if (this.pending != null && event == Event.ACKNOWLEDGED) {
            // important event takes precedence
            event = this.pending;
            this.pending = null;
        }

        for (int a = 0; a < analysers.size(); a++) {
            analysers.get(a).analyse(event, measurement, progress);
        }
    }

    /**
     * An utterance is done, give up the audio focus when nothing is left.
     */
    private synchronized void finished() {
        spoken = Math.max(0, spoken - 1);

        if (spoken == 0 && audio != null) {
            audio.abandonAudioFocus(DefaultMotivator.this);
        }
    }

    private synchronized void speak(String text) {
        if (spoken == 0) {
            audio.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
        }
        spoken++;

        HashMap<String, String> parameters = new HashMap<>();
        parameters.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "spoken" + spoken);

        svenmeier.coxswain.Diagnostics.log("speak " + (text.length() > 40 ? text.substring(0, 40) + "…" : text));
        int result = speech.speak(text, TextToSpeech.QUEUE_ADD, parameters);
        if (result != TextToSpeech.SUCCESS) {
            svenmeier.coxswain.Diagnostics.log("speech refused " + result);
            spoken = Math.max(0, spoken - 1);
        }
    }

    /**
     * Speak a coaching cue, in the robot voice if wanted.
     */
    private void speakCoach(String text) {
        CoachCues.voiceOf(speech, CoachCues.robot(context));
        speak(text);
        CoachCues.voiceOf(speech, false);
    }

    /**
     * Drop what is being said and still queued.
     */
    private synchronized void flush() {
        // a flushing silence keeps the order with what is queued next, other than stop()
        speech.playSilence(1, TextToSpeech.QUEUE_FLUSH, null);
        spoken = 0;
    }

    private void pause() {
        speech.playSilence(50, TextToSpeech.QUEUE_ADD, null);
    }

    private void ringtone(String name) {
        speech.playEarcon(name, TextToSpeech.QUEUE_ADD, null);
    }

    @Override
    public void destroy() {
        speech.shutdown();
        speech = null;

        audio = null;
    }

    /**
     * AudioManager.
     */
    @Override
    public void onAudioFocusChange(int focusChange) {
    }

    /**
     * TextToSpeech.
     */
    @Override
    public void onInit(int status) {
        svenmeier.coxswain.Diagnostics.log("speech init " + status);
        if (status == TextToSpeech.SUCCESS) {
            int language = speech.setLanguage(Locale.getDefault());
            if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                // better any voice than none
                svenmeier.coxswain.Diagnostics.log("speech language " + Locale.getDefault() + " " + language);
                speech.setLanguage(Locale.ENGLISH);
            }

            for (Analyser analyser : analysers) {
                analyser.init();
            }

            initialized = true;
        }
    }

    private void addRingtone(Preference<String> preference, String key) {
        String ringtone = preference.get();
        if (ringtone != null && ringtone.length() > 0) {
            speech.addEarcon(key, ringtone);
        }
    }

    private abstract class Analyser {
        public abstract void init();

		/**
		 * Analyse an event.
         *
         * @param event event
         * @param measurement
         * @param progress current, may be {@code null}
         */
        public abstract void analyse(Event event, Measurement measurement, Gym.Progress progress);

        public abstract void reset();
    }

    /**
     * Analyse segment change.
     */
    private class Change extends Analyser {

        private Preference<Boolean> ringtonesPreference = Preference.getBoolean(context, R.string.preference_audio_ringtones);

        private Preference<String> ringtoneEasyPreference = Preference.getString(context, R.string.preference_audio_ringtone_easy);
        private Preference<String> ringtoneMediumPreference = Preference.getString(context, R.string.preference_audio_ringtone_medium);
        private Preference<String> ringtoneHardPreference = Preference.getString(context, R.string.preference_audio_ringtone_hard);
        private Preference<String> ringtonePeakPreference = Preference.getString(context, R.string.preference_audio_ringtone_peak);

        private Preference<Boolean> speakSegmentPreference = Preference.getBoolean(context, R.string.preference_audio_speak_segment);

        @Override
        public void init() {
            if (ringtonesPreference.get()) {
                addRingtone(ringtoneEasyPreference, key(Difficulty.EASY));
                addRingtone(ringtoneMediumPreference, key(Difficulty.MEDIUM));
                addRingtone(ringtoneHardPreference, key(Difficulty.HARD));
                addRingtone(ringtoneHardPreference, key(Difficulty.PEAK));
            }
        }

        private String key(Difficulty difficulty) {
            return "[" + difficulty.toString() + "]";
        }

        public void analyse(Event event, Measurement measurement, Gym.Progress progress) {
            if (event == Event.PROGRAM_START || event == Event.SEGMENT_CHANGED) {
                if (progress != null) {
                    // the segment takes precedence over anything still to be said
                    flush();

                    ringtone(key(progress.segment.difficulty.get()));

                    if (speakSegmentPreference.get()) {
                        String describe = progress.describeSpoken();
                        if (describe.isEmpty() == false) {
                            pause();
                            speak(describe);
                        }
                    }

                    for (Analyser analyser : analysers) {
                        analyser.reset();
                    }
                }
            }
        }

        @Override
        public void reset() {
        }
    }

    /**
     * Analyse program finish.
     */
    private class Finish extends Analyser {

        private static final String KEY = "[FINISHED]";

        private Preference<Boolean> ringtonesPreference = Preference.getBoolean(context, R.string.preference_audio_ringtones);

        private Preference<String> ringtoneFinishPreference = Preference.getString(context, R.string.preference_audio_ringtone_finish);

        @Override
        public void init() {
            if (ringtonesPreference.get()) {
                addRingtone(ringtoneFinishPreference, KEY);
            }
        }

        public void analyse(Event event, Measurement measurement, Gym.Progress progress) {
            if (event == Event.PROGRAM_FINISHED) {
                ringtone(KEY);
            }
        }

        @Override
        public void reset() {
        }
    }

    /**
     * Analyse segment limit.
     */
    private class Limit extends Analyser {

        private Preference<Boolean> speakLimitPreference = Preference.getBoolean(context, R.string.preference_audio_speak_limit);

        /**
         * Seconds since measurement is under limit.
         */
        private int underLimitSince = -1;

        @Override
        public void init() {
        }

        public void analyse(Event event, Measurement measurement, Gym.Progress progress) {
            if (event != Event.ACKNOWLEDGED || progress == null || speakLimitPreference.get() == false) {
                return;
            }

            if (coachPreference.get() && progress.segment.speed.get() > 0 && progress.segment.strokeRate.get() == 0) {
                // the coach takes care of the split
                return;
            }

            if (progress.inLimit()) {
                underLimitSince = -1;
            } else {
                int now = measurement.getDuration();

                if (underLimitSince == -1) {
                    underLimitSince = now;
                } else if ((now - underLimitSince) > LIMIT_LATENCY) {
                    String limit = progress.describeLimitSpoken();
                    if (limit.isEmpty() == false) {
                        speak(limit);
                    }

                    underLimitSince = now;
                }
            }

        }

        public void reset() {
            underLimitSince = -1;
        }
    }

    /**
     * Encouraging cues when a segment has a target split, or when racing a previous workout.
     */
    private class Coaching extends Analyser {

        /**
         * Seconds at the start of a segment without cues, the segment is announced and the pace settles.
         */
        private static final int SETTLE = 15;

        /**
         * Seconds a new situation has to last before it is announced.
         */
        private static final int STABLE = 4;

        private Preference<Boolean> gapPreference = Preference.getBoolean(context, R.string.preference_audio_coach_gap).fallback(true);

        private CoachCues cues;

        private int second = -1;

        private float speed;

        private int segmentStart;

        private CoachCues.Situation situation;

        private int situationSince;

        private CoachCues.Situation spoken;

        private int spokenAt = -1000;

        private Workout racing;

        private volatile int[] raceDistances;

        /**
         * Meters at which a free row is cheered on next.
         */
        private int freeMark = -1;

        @Override
        public void init() {
            cues = new CoachCues(context, CoachCues.voice(context));
        }

        @Override
        public void analyse(Event event, Measurement measurement, Gym.Progress progress) {
            if (coachPreference.get() == false) {
                return;
            }

            if (gym.pace != racing) {
                loadRace(gym.pace);
            }

            if (Gym.isStrokeCoach(gym.program)) {
                strokeCoach(event);
                return;
            }

            if (freeRow()) {
                cheer(event, measurement);
                return;
            }

            if (event != Event.ACKNOWLEDGED || progress == null) {
                return;
            }

            Segment segment = progress.segment;
            if (segment.difficulty.get() == Difficulty.REST) {
                return;
            }

            int now = measurement.getDuration();
            if (now == second) {
                return;
            }
            second = now;

            int current = measurement.getSpeed();
            if (current <= 0) {
                return;
            }
            speed = (speed <= 0) ? current : (speed * 0.8f + current * 0.2f);

            CoachCues.Situation next;
            int gap;
            if (racing != null) {
                int delta = measurement.getDistance() - paceAt(now);
                next = CoachCues.race(delta);
                gap = Math.abs(delta);
            } else if (segment.speed.get() > 0) {
                float target = 50000f / segment.speed.get();
                float split = 50000f / speed;
                next = CoachCues.split(target, split);
                gap = Math.round(Math.abs(split - target));
            } else {
                return;
            }

            if (next != situation) {
                situation = next;
                situationSince = now;
            }

            if (now - segmentStart < SETTLE || now - situationSince < STABLE) {
                return;
            }

            int wait;
            if (situation != spoken) {
                wait = 12;
            } else if (situation == CoachCues.Situation.ON_PACE || situation == CoachCues.Situation.RACE_LEVEL) {
                wait = 45;
            } else {
                wait = 30;
            }
            if (now - spokenAt < wait) {
                return;
            }

            StringBuilder text = new StringBuilder();
            String gapText = gapPreference.get() ? CoachCues.gap(context, situation, gap) : null;
            if (gapText != null) {
                text.append(gapText).append(". ");
            }
            text.append(cues.next(situation));

            speakCoach(text.toString());
            spoken = situation;
            spokenAt = now;
        }

        /**
         * A free row, not racing anything: no target to coach against, just cheering.
         */
        private boolean freeRow() {
            Program program = gym.program;
            return program != null && Presets.FREE_ROW.equals(program.preset.get()) && gym.pace == null;
        }

        /**
         * Hype at the start of a free row and every 500 m.
         */
        private void cheer(Event event, Measurement measurement) {
            int distance = measurement.getDistance();

            if (event == Event.PROGRAM_START) {
                freeMark = CoachCues.nextMark(distance);
                speakCoach(cues.next(CoachCues.Situation.FREE_START));
                return;
            }

            if (event != Event.ACKNOWLEDGED) {
                return;
            }

            if (freeMark < 0 || distance < freeMark - CoachCues.FREE_EVERY) {
                // joined late or a new workout: count from here
                freeMark = CoachCues.nextMark(distance);
                return;
            }

            if (distance >= freeMark) {
                int mark = distance / CoachCues.FREE_EVERY * CoachCues.FREE_EVERY;
                speakCoach(CoachCues.meters(context, mark) + ". " + cues.next(CoachCues.Situation.FREE_500));
                freeMark = CoachCues.nextMark(distance);
            }
        }

        /**
         * The stroke coach: plain information on calibration, a cue only after each block, by how well it went.
         */
        private void strokeCoach(Event event) {
            if (event == Event.PROGRAM_START) {
                speakCoach(context.getString(R.string.stroke_coach_said_start,
                        svenmeier.coxswain.gym.StrokeCoach.WARMUP + svenmeier.coxswain.gym.StrokeCoach.CALIBRATION));
                return;
            }

            svenmeier.coxswain.gym.StrokeCoach coach = svenmeier.coxswain.gym.StrokeCoach.get();
            if (coach == null) {
                return;
            }

            svenmeier.coxswain.gym.StrokeCoach.Event happened = coach.take();
            svenmeier.coxswain.gym.StrokeCoach.Stroke ideal = coach.getIdeal();
            if (happened == svenmeier.coxswain.gym.StrokeCoach.Event.CALIBRATED) {
                speakCoach(context.getString(R.string.stroke_coach_said_ideal, Math.round(ideal.power), Math.round(ideal.rate)));
                return;
            }
            if (happened == svenmeier.coxswain.gym.StrokeCoach.Event.NONE) {
                return;
            }

            // a block is done: its score, a cue by how well it went, then what to work on
            StringBuilder text = new StringBuilder();
            text.append(context.getString(R.string.stroke_coach_said_block, coach.getBlocks(), Math.max(0, coach.getLastBlock())));
            text.append(' ').append(cues.next(CoachCues.block(coach.getLastBlock())));
            if (coach.getLastTip() != null) {
                text.append(' ').append(context.getResources().getStringArray(R.array.stroke_coach_tips_said)[coach.getLastTip().ordinal()]);
            }
            if (happened == svenmeier.coxswain.gym.StrokeCoach.Event.RAISED) {
                text.append(' ').append(context.getString(R.string.stroke_coach_said_raised, Math.round(ideal.power)));
            } else if (happened == svenmeier.coxswain.gym.StrokeCoach.Event.RECALIBRATING) {
                text.append(' ').append(context.getString(R.string.stroke_coach_said_recalibrate, svenmeier.coxswain.gym.StrokeCoach.CALIBRATION));
            }
            speakCoach(text.toString());
        }

        /**
         * Meters of the pace boat after the given seconds.
         */
        private int paceAt(int seconds) {
            int[] distances = raceDistances;
            if (distances != null && distances.length > 0) {
                int index = Math.min(Math.max(seconds - 1, 0), distances.length - 1);
                return seconds <= 0 ? 0 : distances[index];
            }

            // no details (yet), assume an even pace
            Workout pace = racing;
            if (pace == null || pace.duration.get() <= 0) {
                return 0;
            }
            return (int) Math.min((long) pace.distance.get(), (long) pace.distance.get() * seconds / pace.duration.get());
        }

        private void loadRace(final Workout pace) {
            racing = pace;
            raceDistances = null;

            if (pace == null) {
                return;
            }

            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        List<Snapshot> snapshots = new ArrayList<>(gym.getSnapshots(pace).list());
                        int[] distances = new int[snapshots.size()];
                        for (int s = 0; s < distances.length; s++) {
                            distances[s] = snapshots.get(s).distance.get();
                        }
                        if (racing == pace) {
                            raceDistances = distances;
                        }
                    } catch (Exception ex) {
                        // keep the even pace
                    }
                }
            }).start();
        }

        @Override
        public void reset() {
            segmentStart = Math.max(second, 0);
            situation = null;
            spoken = null;
        }
    }
}
