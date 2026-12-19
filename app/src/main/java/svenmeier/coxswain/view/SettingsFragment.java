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
package svenmeier.coxswain.view;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.util.Log;
import android.widget.Toast;

import androidx.fragment.app.FragmentTransaction;
import androidx.preference.CheckBoxPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import svenmeier.coxswain.Coxswain;
import svenmeier.coxswain.Gym;
import svenmeier.coxswain.R;
import svenmeier.coxswain.analytics.Analytics;
import svenmeier.coxswain.analytics.AnalyticsUploader;
import svenmeier.coxswain.util.PermissionBlock;
import svenmeier.coxswain.view.preference.ResultPreference;

public class SettingsFragment extends PreferenceFragmentCompat {

    private Map<ResultPreference, Integer> requestCodes = new HashMap<>();

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.preferences, rootKey);

        Preference bindings = findPreference(getString(R.string.preference_workout_bindings_reset));
        bindings.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                propoid.util.content.Preference.getEnum(getActivity(), ValueBinding.class, R.string.preference_workout_binding).setList(new ArrayList<ValueBinding>());
                propoid.util.content.Preference.getEnum(getActivity(), ValueBinding.class, R.string.preference_workout_binding_pace).setList(new ArrayList<ValueBinding>());

                return true;
            }
        });

        final CheckBoxPreference external = (CheckBoxPreference) findPreference(getString(R.string.preference_data_external));
        external.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
            @Override
            public boolean onPreferenceChange(Preference preference, Object o) {
                if (Boolean.TRUE.equals(o)) {
                    new PermissionBlock(getActivity()) {
                        @Override
                        protected void onPermissionsApproved() {
                            external.setChecked(true);
                        }
                    }.acquirePermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);

                    return false;
                }

                return true;
            }
        });

        final CheckBoxPreference trace = (CheckBoxPreference) findPreference(getString(R.string.preference_hardware_trace));
        trace.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
            @Override
            public boolean onPreferenceChange(Preference preference, Object o) {
                if (Boolean.TRUE.equals(o)) {
                    new PermissionBlock(getActivity()) {
                        @Override
                        protected void onPermissionsApproved() {
                            trace.setChecked(true);
                        }
                    }.acquirePermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);

                    return false;
                }

                return true;
            }
        });

        findPreference(getString(R.string.preference_backup)).setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                if (new BackupUi(getActivity()).checkIdle()) {
                    startActivityForResult(BackupUi.backupRequest(), REQUEST_BACKUP);
                }
                return true;
            }
        });

        findPreference(getString(R.string.preference_restore)).setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                if (new BackupUi(getActivity()).checkIdle()) {
                    startActivityForResult(BackupUi.restoreRequest(), REQUEST_RESTORE);
                }
                return true;
            }
        });

        findPreference(getString(R.string.preference_analytics_export)).setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                startActivityForResult(BackupUi.analyticsRequest(), REQUEST_ANALYTICS);
                return true;
            }
        });

        setupUpload();

        findPreference(getString(R.string.preference_restore_undo)).setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                BackupUi ui = new BackupUi(getActivity());
                if (ui.checkIdle()) {
                    ui.undo();
                }
                return true;
            }
        });

        Preference log = findPreference(getString(R.string.preference_hardware_log));
        log.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                new PermissionBlock(getActivity()) {
                    @Override
                    protected void onPermissionsApproved() {
                        exportLog();
                    }
                }.acquirePermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                return true;
            }
        });

        Preference coachPreview = findPreference(getString(R.string.preference_audio_coach_preview));
        coachPreview.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                FragmentTransaction transaction = getParentFragmentManager().beginTransaction();
                transaction.replace(R.id.settings_fragment, new CoachCuesFragment());
                transaction.addToBackStack(null);
                transaction.commit();
                return true;
            }
        });

        Preference devices = findPreference(getString(R.string.preference_devices));
        devices.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                FragmentTransaction transaction = getParentFragmentManager().beginTransaction();
                transaction.replace(R.id.settings_fragment, new DevicesFragment());
                transaction.addToBackStack(null);
                transaction.commit();
                return true;
            }
        });
    }

    private final SharedPreferences.OnSharedPreferenceChangeListener uploadListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
        @Override
        public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
            if (key != null && (key.startsWith("analytics_upload_") || key.startsWith(AnalyticsUploader.KEY_ENABLED))) {
                if (getActivity() != null) {
                    updateUpload();
                }
            }
        }
    };

    private void setupUpload() {
        Preference url = findPreference(getString(R.string.preference_analytics_upload_url));
        url.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
            @Override
            public boolean onPreferenceChange(Preference preference, Object value) {
                String text = value == null ? "" : value.toString().trim();
                if (text.length() > 0 && !AnalyticsUploader.isValidUrl(text)) {
                    Toast.makeText(getContext(), R.string.preference_analytics_upload_url_invalid, Toast.LENGTH_LONG).show();
                    return false;
                }
                return true;
            }
        });

        findPreference(getString(R.string.preference_analytics_upload_now)).setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                preference.setSummary(R.string.analytics_upload_sending);
                AnalyticsUploader.get(getContext()).request();
                return true;
            }
        });

        updateUpload();
    }

    private void updateUpload() {
        SharedPreferences preferences = getPreferenceManager().getSharedPreferences();

        String url = preferences.getString(AnalyticsUploader.KEY_URL, null);
        findPreference(getString(R.string.preference_analytics_upload_url)).setSummary(
                url == null || url.trim().isEmpty() ? getString(R.string.preference_analytics_upload_url_none) : url.trim());

        // never show the token itself
        findPreference(getString(R.string.preference_analytics_upload_token)).setSummary(
                AnalyticsUploader.hasToken(preferences) ? R.string.preference_analytics_upload_token_set : R.string.preference_analytics_upload_token_none);

        findPreference(getString(R.string.preference_analytics_upload_now)).setSummary(uploadStatus(preferences));
    }

    private String uploadStatus(SharedPreferences preferences) {
        String state = preferences.getString(AnalyticsUploader.KEY_STATE, null);
        long time = preferences.getLong(AnalyticsUploader.KEY_TIME, 0);
        CharSequence when = time == 0 ? "" : DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
        String error = preferences.getString(AnalyticsUploader.KEY_ERROR, "");
        int rows = preferences.getInt(AnalyticsUploader.KEY_ROWS, 0);

        if (!AnalyticsUploader.isValidUrl(preferences.getString(AnalyticsUploader.KEY_URL, null)) || !AnalyticsUploader.hasToken(preferences)) {
            return getString(R.string.analytics_upload_setup);
        }
        if (AnalyticsUploader.STATE_SENDING.equals(state)) {
            return getString(R.string.analytics_upload_sending);
        } else if (AnalyticsUploader.STATE_OK.equals(state)) {
            if (error.length() > 0) {
                return getString(R.string.analytics_upload_ok_rejected, when, error);
            }
            return getString(R.string.analytics_upload_ok, when, rows);
        } else if (AnalyticsUploader.STATE_RETRY.equals(state)) {
            return getString(R.string.analytics_upload_retry, when, error, waiting());
        } else if (AnalyticsUploader.STATE_TOKEN.equals(state)) {
            return getString(R.string.analytics_upload_token, error);
        } else if (AnalyticsUploader.STATE_URL.equals(state)) {
            return getString(R.string.analytics_upload_url, error);
        }
        return getString(R.string.analytics_upload_idle, waiting());
    }

    private int waiting() {
        try {
            return Analytics.get(getContext()).getQueue().countUnsent();
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        getPreferenceManager().getSharedPreferences().registerOnSharedPreferenceChangeListener(uploadListener);
        updateUpload();
    }

    @Override
    public void onPause() {
        getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(uploadListener);
        super.onPause();
    }

    public static final String LOG_FILE = "coxswain.log";

    private static final int REQUEST_BACKUP = 1000;

    private static final int REQUEST_RESTORE = 1001;

    private static final int REQUEST_ANALYTICS = 1002;

    private void exportLog() {
        int toast;

        try {
            File dir = Coxswain.getExternalFilesDir(getContext());
            dir.mkdirs();
            dir.setReadable(true, false);

            File file = new File(dir, LOG_FILE);

            Runtime.getRuntime().exec(new String[]{"logcat", "-f", file.getAbsolutePath()});

            toast = R.string.preference_hardware_log_finished;
        } catch (IOException e) {
            Log.e(Coxswain.TAG, "expor log failed", e);
            toast = R.string.preference_hardware_log_failed;
        }

        Toast.makeText(getContext(), toast, Toast.LENGTH_LONG).show();
    }

    @Override
    public boolean onPreferenceTreeClick(Preference preference) {
        if (preference instanceof ResultPreference) {
            ResultPreference resultPreference = (ResultPreference) preference;

            Intent intent = resultPreference.getRequest();

            int requestCode = requestCode(resultPreference);
            startActivityForResult(intent, requestCode);

            return true;
        }

        return super.onPreferenceTreeClick(preference);
    }

    private int requestCode(ResultPreference preference) {
        Integer code = requestCodes.get(preference);
        if (code == null) {
            code = requestCodes.size();
            requestCodes.put(preference, code);
        }

        return code;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent intent) {
        if (requestCode == REQUEST_BACKUP || requestCode == REQUEST_RESTORE || requestCode == REQUEST_ANALYTICS) {
            if (resultCode == android.app.Activity.RESULT_OK && intent != null && intent.getData() != null) {
                if (requestCode == REQUEST_ANALYTICS) {
                    new BackupUi(getActivity()).exportAnalytics(intent.getData());
                } else if (requestCode == REQUEST_BACKUP) {
                    new BackupUi(getActivity()).backup(intent.getData());
                } else {
                    new BackupUi(getActivity()).restore(intent.getData());
                }
            }
            return;
        }

        if (resultCode != 0) {
            for (Map.Entry<ResultPreference, Integer> entry : requestCodes.entrySet()) {
                if (entry.getValue() == requestCode) {
                    entry.getKey().onResult(intent);
                    return;
                }
            }
        }

        super.onActivityResult(requestCode, resultCode, intent);
    }
}