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
package svenmeier.coxswain.gym;

import android.content.Context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import svenmeier.coxswain.R;

/**
 * The built-in preset rows. Each one is stored as an ordinary {@link Program} with its
 * {@link Program#preset} set to the key, so it can be shown apart from the user's own programs
 * and restored if missing.
 */
public class Presets {

	/**
	 * A program without target, rowed until the user stops.
	 */
	public static final String FREE_ROW = "free_row";

	/**
	 * A free row coached towards the rower's ideal stroke.
	 */
	public static final String STROKE_COACH = "stroke_coach";

	public enum Category {
		INTERVALS(R.string.preset_category_intervals),
		STEADY(R.string.preset_category_steady),
		TESTS(R.string.preset_category_tests),
		GOALS(R.string.preset_category_goals),
		TECHNIQUE(R.string.preset_category_technique),
		FREE(R.string.preset_category_free);

		public final int label;

		Category(int label) {
			this.label = label;
		}
	}

	public static abstract class Preset {
		public final String key;
		public final Category category;
		/**
		 * effort from 1 (easy) to 5 (max)
		 */
		public final int effort;

		Preset(String key, Category category, int effort) {
			this.key = key;
			this.category = category;
			this.effort = effort;
		}

		protected abstract String name(Context context);

		protected abstract void segments(List<Segment> segments);

		public Program create(Context context) {
			Program program = new Program(name(context));
			program.preset.set(key);

			List<Segment> segments = program.getSegments();
			segments.clear();
			segments(segments);

			return program;
		}
	}

	private static final List<Preset> ALL = new ArrayList<>();

	static {
		ALL.add(new Preset(FREE_ROW, Category.FREE, 1) {
			protected String name(Context context) {
				return context.getString(R.string.preset_free_row);
			}

			protected void segments(List<Segment> segments) {
				// no target at all
				segments.add(new Segment(Difficulty.EASY).setDuration(0));
			}
		});
		ALL.add(new Preset(STROKE_COACH, Category.FREE, 3) {
			protected String name(Context context) {
				return context.getString(R.string.preset_stroke_coach);
			}

			protected void segments(List<Segment> segments) {
				// no target but the ideal stroke
				segments.add(new Segment(Difficulty.EASY).setDuration(0));
			}
		});

		intervals("intervals_8x500", R.string.preset_8x500, 4, 8, new Segment(Difficulty.HARD).setDistance(500), new Segment(Difficulty.REST).setDuration(60));
		intervals("intervals_4x1000", R.string.preset_4x1000, 4, 4, new Segment(Difficulty.HARD).setDistance(1000), new Segment(Difficulty.REST).setDuration(120));
		intervals("intervals_tabata", R.string.preset_tabata, 5, 8, new Segment(Difficulty.PEAK).setDuration(20), new Segment(Difficulty.EASY).setDuration(10));
		intervals("intervals_10x1min", R.string.preset_10x1min, 3, 10, new Segment(Difficulty.HARD).setDuration(60), new Segment(Difficulty.EASY).setDuration(60));
		ALL.add(new Preset("intervals_pyramid", Category.INTERVALS, 4) {
			protected String name(Context context) {
				return context.getString(R.string.preset_pyramid);
			}

			protected void segments(List<Segment> segments) {
				int[] meters = {250, 500, 750, 500, 250};
				for (int i = 0; i < meters.length; i++) {
					if (i > 0) {
						segments.add(new Segment(Difficulty.REST).setDuration(60));
					}
					segments.add(new Segment(Difficulty.HARD).setDistance(meters[i]));
				}
			}
		});

		minutes("steady_20", 20, Difficulty.EASY, 2);
		minutes("steady_30", 30, Difficulty.EASY, 2);
		minutes("steady_45", 45, Difficulty.EASY, 1);
		minutes("steady_60", 60, Difficulty.EASY, 1);

		meters("test_500", 500, Difficulty.PEAK, 5);
		meters("test_2000", 2000, Difficulty.PEAK, 5);
		meters("test_5000", 5000, Difficulty.HARD, 4);
		meters("test_10000", 10000, Difficulty.MEDIUM, 3);
		ALL.add(new Preset("test_half", Category.TESTS, 3) {
			protected String name(Context context) {
				return context.getString(R.string.preset_half_marathon);
			}

			protected void segments(List<Segment> segments) {
				segments.add(new Segment(Difficulty.MEDIUM).setDistance(21097));
			}
		});

		ALL.add(new Preset("goal_200kcal", Category.GOALS, 3) {
			protected String name(Context context) {
				return String.format(context.getString(R.string.energy_kilocalories), 200);
			}

			protected void segments(List<Segment> segments) {
				segments.add(new Segment(Difficulty.MEDIUM).setEnergy(200));
			}
		});
		ALL.add(new Preset("goal_500strokes", Category.GOALS, 2) {
			protected String name(Context context) {
				return String.format(context.getString(R.string.strokes_count), 500);
			}

			protected void segments(List<Segment> segments) {
				segments.add(new Segment(Difficulty.MEDIUM).setStrokes(500));
			}
		});

		ALL.add(new Preset("technique_rate", Category.TECHNIQUE, 1) {
			protected String name(Context context) {
				return context.getString(R.string.preset_technique_rate);
			}

			protected void segments(List<Segment> segments) {
				// the stroke rate limit is a minimum: stay at 18 or above
				segments.add(new Segment(Difficulty.EASY).setDuration(20 * 60).setStrokeRate(18));
			}
		});
	}

	private static void intervals(String key, final int name, int effort, final int count, final Segment work, final Segment rest) {
		ALL.add(new Preset(key, Category.INTERVALS, effort) {
			protected String name(Context context) {
				return context.getString(name);
			}

			protected void segments(List<Segment> segments) {
				for (int i = 0; i < count; i++) {
					if (i > 0) {
						segments.add(rest.duplicate());
					}
					segments.add(work.duplicate());
				}
			}
		});
	}

	private static void minutes(String key, final int minutes, final Difficulty difficulty, int effort) {
		ALL.add(new Preset(key, Category.STEADY, effort) {
			protected String name(Context context) {
				return String.format(context.getString(R.string.preset_steady_minutes), minutes);
			}

			protected void segments(List<Segment> segments) {
				segments.add(new Segment(difficulty).setDuration(minutes * 60));
			}
		});
	}

	private static void meters(String key, final int meters, final Difficulty difficulty, int effort) {
		ALL.add(new Preset(key, Category.TESTS, effort) {
			protected String name(Context context) {
				return String.format(context.getString(R.string.preset_test_meters), meters);
			}

			protected void segments(List<Segment> segments) {
				segments.add(new Segment(difficulty).setDistance(meters));
			}
		});
	}

	public static List<Preset> all() {
		return Collections.unmodifiableList(ALL);
	}

	/**
	 * Get the index of a preset, for sorting.
	 */
	public static int indexOf(String key) {
		for (int i = 0; i < ALL.size(); i++) {
			if (ALL.get(i).key.equals(key)) {
				return i;
			}
		}
		return Integer.MAX_VALUE;
	}

	/**
	 * @return preset or {@code null}
	 */
	public static Preset get(String key) {
		if (key != null) {
			for (Preset preset : ALL) {
				if (preset.key.equals(key)) {
					return preset;
				}
			}
		}
		return null;
	}
}
