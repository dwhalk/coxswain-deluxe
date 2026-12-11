/*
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

import java.util.ArrayList;
import java.util.List;

import propoid.db.Match;
import propoid.db.Order;
import propoid.util.content.Preference;
import svenmeier.coxswain.gym.Program;
import svenmeier.coxswain.gym.Segment;
import svenmeier.coxswain.gym.Snapshot;
import svenmeier.coxswain.gym.Workout;

/**
 * Personal bests of a program.
 * <ul>
 *     <li>timed programs (every segment has a duration target): the longest distance,</li>
 *     <li>all others (distance, strokes, energy, intervals): the fastest time.</li>
 * </ul>
 * Only completed workouts started after {@link #since(Context)} count, so bests can be reset
 * without deleting any workout.
 */
public class Bests {

	public static class Result {

		public final Program program;

		public final boolean timed;

		/**
		 * completed workouts, newest first
		 */
		public final List<Workout> attempts = new ArrayList<>();

		/**
		 * the best workout or {@code null}
		 */
		public Workout best;

		/**
		 * fastest 500 m of all attempts in seconds, or a negative value if unknown
		 */
		public float fastest500 = -1;

		/**
		 * average pulse, stroke rate and speed (cm/s) of the best workout, 0 if unknown
		 */
		public int bestPulse, bestStrokeRate;

		Result(Program program) {
			this.program = program;
			this.timed = program.isTimed();
		}

		/**
		 * duration in seconds or distance in meters
		 */
		public int value(Workout workout) {
			return timed ? workout.distance.get() : workout.duration.get();
		}
	}

	/**
	 * Time from which bests count, 0 for all time.
	 */
	public static long since(Context context) {
		return Preference.getLong(context, R.string.preference_bests_since).fallback(0L).get();
	}

	public static void reset(Context context) {
		Preference.getLong(context, R.string.preference_bests_since).set(System.currentTimeMillis());
	}

	/**
	 * Find the bests of a program - do not call on the main thread with details.
	 *
	 * @param details also evaluate snapshots for fastest 500 m and averages
	 */
	public static Result of(Gym gym, Program program, long since, boolean details) {
		Result result = new Result(program);

		if (program.isOpen()) {
			// nothing to race in a free row
			return result;
		}

		Match<Workout> workouts = gym.getWorkouts(program);
		for (Workout workout : workouts.list(Order.descending(workouts.getPrototype().start))) {
			if (workout.start.get() == null || workout.start.get() < since) {
				continue;
			}
			if (completed(program, workout) == false) {
				continue;
			}
			result.attempts.add(workout);

			if (result.best == null || better(result, workout, result.best)) {
				result.best = workout;
			}
		}

		if (details) {
			for (Workout workout : result.attempts) {
				List<Snapshot> snapshots = gym.getSnapshots(workout).list();
				float fastest = fastest(snapshots, 500);
				if (fastest > 0 && (result.fastest500 < 0 || fastest < result.fastest500)) {
					result.fastest500 = fastest;
				}

				if (workout == result.best && snapshots.isEmpty() == false) {
					long pulse = 0, rate = 0;
					int pulses = 0, rates = 0;
					for (Snapshot snapshot : snapshots) {
						if (snapshot.pulse.get() > 0) {
							pulse += snapshot.pulse.get();
							pulses++;
						}
						if (snapshot.strokeRate.get() > 0) {
							rate += snapshot.strokeRate.get();
							rates++;
						}
					}
					result.bestPulse = pulses == 0 ? 0 : (int) (pulse / pulses);
					result.bestStrokeRate = rates == 0 ? 0 : (int) (rate / rates);
				}
			}
		}

		return result;
	}

	private static boolean better(Result result, Workout candidate, Workout best) {
		if (result.timed) {
			return candidate.distance.get() > best.distance.get();
		} else {
			return candidate.duration.get() < best.duration.get();
		}
	}

	/**
	 * Did the workout reach the end of the program.
	 */
	static boolean completed(Program program, Workout workout) {
		int distance = 0, duration = 0, strokes = 0, energy = 0;
		for (Segment segment : program.getSegments()) {
			distance += segment.distance.get();
			duration += segment.duration.get();
			strokes += segment.strokes.get();
			energy += segment.energy.get();
		}

		return workout.distance.get() >= distance
				&& workout.duration.get() >= duration
				&& workout.strokes.get() >= strokes
				&& workout.energy.get() >= energy;
	}

	/**
	 * Fastest time over a distance, from snapshots taken each second.
	 *
	 * @return seconds or -1 if the distance was not reached
	 */
	public static float fastest(List<Snapshot> snapshots, int meters) {
		int count = snapshots.size();
		// distance at second t, distance[0] is the start
		int[] distance = new int[count + 1];
		for (int i = 0; i < count; i++) {
			distance[i + 1] = snapshots.get(i).distance.get();
		}

		float fastest = -1;
		int end = 1;
		for (int start = 0; start < count; start++) {
			if (end <= start) {
				end = start + 1;
			}
			while (end <= count && distance[end] - distance[start] < meters) {
				end++;
			}
			if (end > count) {
				break;
			}

			// interpolate within the last second
			int before = distance[end - 1] - distance[start];
			int step = distance[end] - distance[end - 1];
			float seconds = (end - 1 - start) + (step <= 0 ? 1f : (meters - before) / (float) step);

			if (fastest < 0 || seconds < fastest) {
				fastest = seconds;
			}
		}
		return fastest;
	}

	/**
	 * Format seconds as m:ss.t
	 */
	public static String formatTenths(float seconds) {
		int tenths = Math.round(seconds * 10);
		int minutes = tenths / 600;
		int rest = tenths % 600;
		return String.format("%d:%02d.%d", minutes, rest / 10, rest % 10);
	}

	public static String formatSeconds(int seconds) {
		int hours = seconds / 3600;
		if (hours > 0) {
			return String.format("%d:%02d:%02d", hours, (seconds / 60) % 60, seconds % 60);
		}
		return String.format("%d:%02d", seconds / 60, seconds % 60);
	}

	public static String format(Context context, Result result, Workout workout) {
		if (result.timed) {
			return String.format(context.getString(R.string.distance_meters), workout.distance.get());
		} else {
			return formatSeconds(workout.duration.get());
		}
	}
}
