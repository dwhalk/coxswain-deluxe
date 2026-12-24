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
package svenmeier.coxswain.rower.wired;

import java.util.ArrayList;
import java.util.List;

import svenmeier.coxswain.gym.Measurement;
import svenmeier.coxswain.rower.ITrace;
import svenmeier.coxswain.rower.wired.usb.Consumer;
import svenmeier.coxswain.rower.wired.usb.ITransfer;

public class Protocol4 implements IProtocol {

    public static final String VERSION_UNKOWN = null;

    private static final long DEFAULT_THROTTLE = 25;

    private final ITransfer transfer;

    private final ITrace trace;

    private List<Field> fields = new ArrayList<>();

    private RatioCalculator ratioCalculator;

    private PowerCalculator powerCalculator;

    private int cycle = 0;

    private long throttle = DEFAULT_THROTTLE;

    private String version = VERSION_UNKOWN;

    private boolean resetting;

    private long lastTransfer = 0;

    private long lastPing = 0;

    private long lastDuration = 0;

    /**
     * No stroke for this long means the rower has stopped.
     */
    private static final long STOPPED = 6000;

    private long lastStroke = 0;

    /**
     * Extra registers read while recording: three fast ones, then a slow one.
     */
    private static final String[] PROBE_FAST = {
            "IRS054", "IRD055", "IRS142", "IRS143", "IRD1A5", "IRD148", "IRD1A1"
    };

    private static final String[] PROBE_SLOW = {
            "IRS083", "IRS084", "IRS0A9", "IRT080", "IRD1E8", "IRD1EA", "IRD1EC", "IRD1EE",
            "IRS03E", "IRS040", "IRS041", "IRS042", "IRS047", "IRS049", "IRS00D", "IRS00F",
            "IRD1A3", "IRD1A7", "IRS14C", "IRD14D", "IRS1F9", "IRD1E2"
    };

    /**
     * The pace from the S4's distance, over the last strokes.
     */
    private final svenmeier.coxswain.rower.DistancePace distancePace = new svenmeier.coxswain.rower.DistancePace();

    /**
     * The speed register, an average in cm per second.
     */
    private int registerSpeed;

    private S4Probe probe;

    private final svenmeier.coxswain.rower.ForceCurve forceCurve = new svenmeier.coxswain.rower.ForceCurve();

    private int probeCount;

    public Protocol4(ITransfer transfer, ITrace aTrace) {
        this.transfer = transfer;

        transfer.setTimeout(50);
        transfer.setBaudrate(115200);

        this.trace = aTrace;
        aTrace.comment("protocol 4");

        this.ratioCalculator = new RatioCalculator();
        this.powerCalculator = new PowerCalculator(trace);

        fields.add(new Field("USB", "_WR_") {

            /**
             * Output once only.
             */
            @Override
            protected void onAfterOutput() {
                this.request = null;
            }

            @Override
            protected void onInput(String message, Measurement measurement) {
                onHandshake();

                trace.comment("handshake complete");

                removeField(this);
            }
        });
    }

    private void onHandshake() {
        cycle = 0;

        fields.add(new Field("IV?", "IV") {

            /**
             * Output once only.
             */
            @Override
            protected void onAfterOutput() {
                this.request = null;
            }

            @Override
            protected void onInput(String message, Measurement measurement) {
                version = message.substring(response.length());

                trace.comment("version " + version);

                if (probe != null) {
                    probe.onVersion(version);
                }

                removeField(this);
            }
        });

        fields.add(new Field(null, "PING") {
            @Override
            protected void onInput(String message, Measurement measurement) {
                lastPing = now();
            }
        });

        fields.add(new Field(null, "ERROR") {
            @Override
            protected void onInput(String message, Measurement measurement) {
                errors++;
            }
        });

        fields.add(new Field(null, null) {
            /**
             * Pulses counted in the last 25 ms: the flywheel's speed, for the force curve.
             */
            @Override
            protected boolean input(String message, Measurement measurement) {
                if (S4Probe.isPulses(message)) {
                    forceCurve.onPulses(Integer.parseInt(message.substring(1), 16), now());
                    return true;
                }
                return false;
            }
        });

        fields.add(new Field(null, "SS") {
            @Override
            protected void onInput(String message, Measurement measurement) {
                lastStroke = now();

                forceCurve.onStrokeStart(lastStroke);
                distancePace.onCatch(lastStroke);
                ratioCalculator.strokeStart(measurement, lastStroke);
                powerCalculator.strokeStart(measurement, lastStroke);
            }
        });

        fields.add(new Field(null, "SE") {
            @Override
            protected void onInput(String message, Measurement measurement) {
                forceCurve.onStrokeEnd(now());
                ratioCalculator.strokeEnd(measurement, now());
            }
        });

        fields.add(new NumberField(0x140, NumberField.DOUBLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (resetting == false) {
                    measurement.setStrokes(value);
                }
            }
        });

        fields.add(new NumberField(0x057, NumberField.DOUBLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (resetting == false) {
                    measurement.setDistance(value);
                }
            }
        });

        fields.add(new NumberField(0x054, NumberField.TRIPLE_BYTE) {
            /**
             * The S4's fine distance: meters high and low byte, then tenths of a meter, for the pace.
             */
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (resetting) {
                    return;
                }
                distancePace.onDistance(now(), (value >> 8) * 10 + Math.min(9, value & 0xFF));

                updateSpeed(measurement);
            }
        });

        fields.add(new NumberField(0x14A, NumberField.DOUBLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                registerSpeed = value;

                updateSpeed(measurement);
            }
        });

        fields.add(new NumberField(0x1A9, NumberField.SINGLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (isIdleNotPaused(value)) {
                    value = 0;
                }

                measurement.setStrokeRate(value);
            }
        });

        fields.add(new NumberField(0x1A0, NumberField.SINGLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (value > 0) {
                    // Waterrower is sending pulse
                    measurement.setPulse(value);
                }
            }
        });

        fields.add(new NumberField(0x088, NumberField.DOUBLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (isIdleNotPaused(value)) {
                    powerCalculator.clear(measurement);
                } else {
                    powerCalculator.power(measurement, value);
                }
            }
        });

        fields.add(new NumberField(0x08A, NumberField.TRIPLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (resetting == false) {
                    measurement.setEnergy(value / 1000);
                }
            }
        });

        fields.add(new NumberField(0x1E0, NumberField.SINGLE_BYTE) {
            @Override
            protected void onUpdate(int value, Measurement measurement) {
                // duration hundredth
            }
        });

        fields.add(new NumberField(0x1E1, NumberField.TRIPLE_BYTE) {
			/**
			 * Duration is sent in decimal representation.
             */
            @Override
            protected int fromAscii(String data, int start) {
                int total = 0;

                for (int c = start; c < data.length(); c++) {
                    total *= c % 2 == 0 ? 6 : 10;

                    int codepoint = (int)data.charAt(c);
                    int digit = codepoint - CODEPOINT_0;

                    total += digit;
                }

                return total;
            }

            @Override
            protected void onUpdate(int value, Measurement measurement) {
                if (value != measurement.getDuration()) {
                    lastDuration = now();
                }

                if (resetting == false) {
                    measurement.setDuration(value);
                }
            }
        });

        if (probe != null) {
            // three slots, so the usual values are still read often
            for (int p = 0; p < 3; p++) {
                fields.add(new ProbeField());
            }
        }
    }

    /**
     * The current speed: how fast the S4's own distance went up over the last strokes, so the split
     * agrees with the monitor's meters. Without distances yet the flywheel's pulses over the last
     * stroke, and last the averaged speed register.
     */
    private void updateSpeed(Measurement measurement) {
        long now = now();

        int fromDistance = distancePace.getSpeed(now);
        int fromPulses = forceCurve.getSpeed(now);

        int speed;
        String source;
        if (isIdleNotPaused(0)) {
            speed = 0;
            source = "idle";
        } else if (fromDistance >= 0) {
            speed = fromDistance;
            source = "distance";
        } else if (fromPulses >= 0) {
            speed = fromPulses;
            source = "pulses";
        } else {
            speed = registerSpeed;
            source = "register";
        }

        measurement.setSpeed(speed);

        if (now - lastSpeedLog >= 10000) {
            // where the split comes from, to check it against the monitor in the diagnostic log
            lastSpeedLog = now;
            String text = String.format(java.util.Locale.US, "speed %d from %s: distance %d, pulses %d, register %d, %s, S4 errors %d",
                    speed, source, fromDistance, fromPulses, registerSpeed, distancePace.describe(), errors);
            trace.comment(text);
            svenmeier.coxswain.Diagnostics.log(text);
        }
    }

    private long lastSpeedLog;

    /**
     * Requests the S4 answered with an error, for the diagnostic log.
     */
    private int errors;

    /**
     * When the rower is idle (i.e. no rudder movement) and not paused - used to clear
     * values as the S4 does it too.
     */
    private boolean isIdleNotPaused(int value) {
        long now = now();

        boolean idle = (now - lastPing) < 2000;
        boolean paused = (now - lastDuration) > 2000;

        return idle && !paused;
    }

    public void setThrottle(long throttle) {
        this.throttle = throttle;
    }

    public String getVersion() {
        return version;
    }

    private Field nextField() {
        for (int f = 0; f < fields.size(); f++) {
            cycle = cycle % fields.size();

            Field field = fields.get(cycle);

            cycle++;

            if (field.request != null) {
                return field;
            }
        }

        return null;
    }

    private boolean inputField(Measurement measurement, String message) {

        for (int f = 0; f < fields.size(); f++) {
            if (fields.get(f).input(message, measurement)) {
                return true;
            }
        }

        return false;
    }

    public void transfer(Measurement measurement) {

        input(measurement);

        if (probe != null) {
            probe.onMeasurement(measurement);
        }

        if (lastStroke > 0 && now() - lastStroke > STOPPED) {
            // power is only updated on stroke start, so drop it when strokes stop
            lastStroke = 0;
            powerCalculator.clear(measurement);
            trace.comment("stopped");
        }

        if (now() - lastTransfer < throttle) {
            return;
        }
        lastTransfer = now();

        output();
    }

    private void output() {
        Field field = nextField();
        if (field != null) {
            String request = field.request;

            trace.onOutput(request);

            byte[] output = new byte[request.length() + 2];
            int c = 0;
            for (; c < request.length(); c++) {
                output[c] = (byte)request.charAt(c);
            }
            output[c++] = (byte)'\r';
            output[c++] = (byte)'\n';
            transfer.produce(output);

            field.onAfterOutput();
        }
    }

    private void input(Measurement measurement) {

        Consumer consumer = transfer.consumer();
        while (consumer.hasNext()) {
            char character = (char)consumer.next();
            if (character == '\n' || character == '\r') {
                String message = new String(consumer.consumed()).trim();
                if (message.isEmpty() == false) {
                    trace.onInput(message);

                    if (probe != null) {
                        probe.onMessage(message, now());
                    }

                    if (inputField(measurement, message) == false) {
                        trace.comment("unrecognized");
                    }
                }
            }
        }
    }

    @Override
    public void reset() {
        Field reset = new Field("RESET", null) {
            /**
             * Remove immediately.
             */
            @Override
            protected void onAfterOutput() {
                removeField(this);

                resetting = false;
            }
        };
        addField(reset);

        // prevent duration, distance and strokes from being read until reset was send
        resetting = true;

        ratioCalculator.clear(now());
        forceCurve.reset();
        distancePace.reset();
        registerSpeed = 0;

        if (probe != null) {
            probe.onReset();
        }
    }

    /**
     * Read extra registers and keep everything the S4 sends, for comparing the app with the display.
     * Call before the handshake.
     */
    /**
     * The force curves of the strokes.
     */
    public svenmeier.coxswain.rower.ForceCurve getForceCurve() {
        return forceCurve;
    }

    public void setProbe(S4Probe probe) {
        this.probe = probe;

        trace.comment("recording");
    }

    /**
     * Current time, replays of recordings use the recorded times.
     */
    protected long now() {
        return System.currentTimeMillis();
    }

    private String nextProbe() {
        int count = probeCount++;

        if (count % 4 == 3) {
            return PROBE_SLOW[(count / 4) % PROBE_SLOW.length];
        } else {
            return PROBE_FAST[(count - count / 4) % PROBE_FAST.length];
        }
    }

    /**
     * Requests one extra register after another, the probe keeps the values.
     */
    private class ProbeField extends Field {

        ProbeField() {
            this.request = nextProbe();
        }

        @Override
        protected boolean input(String message, Measurement measurement) {
            if (message.length() > 6 && message.startsWith("ID")) {
                String address = message.substring(3, 6);
                for (String fast : PROBE_FAST) {
                    if (fast.endsWith(address)) {
                        return true;
                    }
                }
                for (String slow : PROBE_SLOW) {
                    if (slow.endsWith(address)) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        protected void onAfterOutput() {
            this.request = nextProbe();
        }
    }

    private void addField(Field field) {
        fields.add(field);
    }

    private void removeField(Field field) {
        fields.remove(field);
    }
}