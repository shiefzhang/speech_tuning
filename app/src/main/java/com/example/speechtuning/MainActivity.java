package com.example.speechtuning;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TabHost;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String TAG = "SpeechTuning";
    private static final int REQUEST_RECORD_AUDIO = 1001;
    private static final int REQUEST_PICK_MODEL = 1002;
    private static final String PREFS = "speech_tuning";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_MODEL_PATH = "model_path";
    private static final String KEY_MODEL_NAME = "model_name";
    private static final String KEY_THREAD_COUNT = "thread_count";
    private static final String KEY_TRANSCRIPTION_MODE = "transcription_mode";
    private static final String KEY_GROQ_API_KEY = "groq_api_key";
    private static final String KEY_GROQ_MODEL = "groq_model";
    private static final String MODE_LOCAL = "local";
    private static final String MODE_GROQ = "groq";
    private static final String DEFAULT_GROQ_MODEL = "whisper-large-v3-turbo";
    private static final int DEFAULT_THREAD_COUNT = 4;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final LocalWhisperEngine localWhisperEngine = new LocalWhisperEngine();
    private final Set<String> selectedSampleIds = new HashSet<>();

    private FrameLayout contentHost;
    private FrameLayout recordPageHost;
    private FrameLayout samplesPageHost;
    private FrameLayout settingsPageHost;
    private TabHost tabHost;
    private ProgressBar progressBar;
    private TextView statusText;

    private Button recordButton;
    private Button transcribeButton;
    private Button saveSampleButton;
    private EditText correctedTextInput;

    private EditText serverUrlInput;
    private EditText groqApiKeyInput;
    private TextView modelText;
    private Spinner transcriptionModeSpinner;
    private Spinner groqModelSpinner;
    private Spinner threadSpinner;

    private WavRecorder recorder;
    private File audioFile;
    private MediaPlayer mediaPlayer;
    private boolean recording;
    private int currentTab = 0;
    private String selectedLanguage = "auto";
    private String detectedLanguage = "";
    private String transcriptionId;
    private String localModelVersion = "未选择";
    private int transcriptionProgress;
    private Runnable transcriptionProgressRunnable;
    private long transcriptionStartedAtMs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadPreferences();
        installBundledDefaultModelIfNeeded();
        setContentView(R.layout.activity_main);
        bindRootViews();
        ensureRecordPermission();
        tabHost.setCurrentTabByTag("record");
        showRecordPage();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
        stopRecordingIfNeeded();
        stopPlayback();
        localWhisperEngine.releaseModel();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_PICK_MODEL && resultCode == RESULT_OK && data != null && data.getData() != null) {
            copySelectedModel(data.getData());
        }
    }

    private void bindRootViews() {
        tabHost = findViewById(android.R.id.tabhost);
        recordPageHost = findViewById(R.id.page_record);
        samplesPageHost = findViewById(R.id.page_samples);
        settingsPageHost = findViewById(R.id.page_settings);
        progressBar = findViewById(R.id.progress_bar);
        statusText = findViewById(R.id.status_text);
        tabHost.setup();
        tabHost.addTab(tabHost.newTabSpec("record")
                .setIndicator(tabIndicator("录音", R.drawable.ic_tab_record))
                .setContent(R.id.page_record));
        tabHost.addTab(tabHost.newTabSpec("samples")
                .setIndicator(tabIndicator("列表", R.drawable.ic_tab_samples))
                .setContent(R.id.page_samples));
        tabHost.addTab(tabHost.newTabSpec("settings")
                .setIndicator(tabIndicator("设置", R.drawable.ic_tab_settings))
                .setContent(R.id.page_settings));
        tabHost.setOnTabChangedListener(tabId -> {
            if ("record".equals(tabId)) {
                showRecordPage();
            } else if ("samples".equals(tabId)) {
                showListPage();
            } else if ("settings".equals(tabId)) {
                showSettingsPage();
            }
        });
    }

    private void showRecordPage() {
        currentTab = 0;
        contentHost = recordPageHost;
        LinearLayout root = pageRoot();

        TextView title = title("录音标注");
        root.addView(title, matchWrap());
        root.requestFocus();
        root.addView(subtitle("录音、本地模型自动识别语言并转文字、修正文稿，然后保存为本地样本。"), matchWrap());

        TextView languageMode = pill("语言：自动识别", 0xFF1B7F45, 0xFFE8F5EC);
        root.addView(languageMode, withTopMargin(matchWrap(), 18));

        recordButton = new Button(this);
        recordButton.setText("开始录音");
        recordButton.setAllCaps(false);
        recordButton.setOnClickListener(v -> toggleRecording());
        root.addView(recordButton, withTopMargin(matchWrap(), 14));

        transcribeButton = new Button(this);
        transcribeButton.setText("本地模型转文字");
        transcribeButton.setAllCaps(false);
        transcribeButton.setEnabled(audioFile != null && audioFile.exists());
        transcribeButton.setOnClickListener(v -> transcribeAudioLocally());
        root.addView(transcribeButton, withTopMargin(matchWrap(), 10));

        correctedTextInput = new EditText(this);
        correctedTextInput.setHint("转写结果会显示在这里，修正后保存为样本。");
        correctedTextInput.setMinLines(9);
        correctedTextInput.setGravity(Gravity.TOP | Gravity.START);
        root.addView(correctedTextInput, withTopMargin(matchWrap(), 14));

        saveSampleButton = new Button(this);
        saveSampleButton.setText("保存为样本");
        saveSampleButton.setAllCaps(false);
        saveSampleButton.setEnabled(false);
        saveSampleButton.setOnClickListener(v -> saveCurrentSample());
        root.addView(saveSampleButton, withTopMargin(matchWrap(), 10));

        contentHost.removeAllViews();
        contentHost.addView(wrapScroll(root));
        setStatus("状态：等待录音。当前模型：" + getSelectedModelName());
    }

    private void showListPage() {
        currentTab = 1;
        contentHost = samplesPageHost;
        LinearLayout root = pageRoot();
        root.requestFocus();

        JSONArray samples = loadSamples();
        Set<String> liveSampleIds = new HashSet<>();
        for (int i = 0; i < samples.length(); i++) {
            JSONObject sample = samples.optJSONObject(i);
            if (sample == null) {
                continue;
            }
            liveSampleIds.add(sample.optString("id"));
        }
        selectedSampleIds.retainAll(liveSampleIds);

        LinearLayout tools = panel();
        LinearLayout titleRow = rowLayout();
        CheckBox selectAll = new CheckBox(this);
        selectAll.setChecked(samples.length() > 0 && selectedSampleIds.size() == samples.length());
        selectAll.setEnabled(samples.length() > 0);
        selectAll.setOnCheckedChangeListener((button, checked) -> {
            selectedSampleIds.clear();
            if (checked) {
                selectedSampleIds.addAll(liveSampleIds);
            }
            showListPage();
        });
        titleRow.addView(selectAll, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        titleBlock.addView(text("样本列表", 22, 0xFF111827, true), matchWrap());
        titleBlock.addView(text("共 " + samples.length() + " 条，已选择 " + selectedSampleIds.size() + " 条", 13, 0xFF64748B, false), matchWrap());
        titleRow.addView(titleBlock, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        tools.addView(titleRow, matchWrap());

        LinearLayout actionRow = rowLayout();
        Button uploadSelectedButton = primaryButton(selectedSampleIds.isEmpty() ? "上传所选" : "上传所选(" + selectedSampleIds.size() + ")");
        uploadSelectedButton.setEnabled(!selectedSampleIds.isEmpty());
        uploadSelectedButton.setOnClickListener(v -> uploadSelectedSamples());
        Button deleteSelectedButton = dangerButton(selectedSampleIds.isEmpty() ? "删除所选" : "删除所选(" + selectedSampleIds.size() + ")");
        deleteSelectedButton.setEnabled(!selectedSampleIds.isEmpty());
        deleteSelectedButton.setOnClickListener(v -> confirmDeleteSelectedSamples());
        actionRow.addView(uploadSelectedButton, actionParams());
        actionRow.addView(deleteSelectedButton, actionParams());
        tools.addView(actionRow, withTopMargin(matchWrap(), 10));
        root.addView(tools, withTopMargin(matchWrap(), 12));

        if (samples.length() == 0) {
            root.addView(emptyText("暂无样本，请先到录音页保存样本。"), withTopMargin(matchWrap(), 24));
        } else {
            for (int i = samples.length() - 1; i >= 0; i--) {
                JSONObject sample = samples.optJSONObject(i);
                if (sample != null) {
                    root.addView(sampleView(sample), withTopMargin(matchWrap(), 12));
                }
            }
        }

        contentHost.removeAllViews();
        contentHost.addView(wrapScroll(root));
        setStatus("状态：本地样本 " + samples.length() + " 条");
    }

    private void showSettingsPage() {
        currentTab = 2;
        contentHost = settingsPageHost;
        LinearLayout root = pageRoot();
        root.addView(title("设置"), matchWrap());
        root.requestFocus();
        root.addView(subtitle("可以选择本地 Whisper 或 Groq 在线转写；服务器只用于上传标注样本。"), matchWrap());

        TextView modeLabel = text("转写模式", 15, 0xFF334155, true);
        root.addView(modeLabel, withTopMargin(matchWrap(), 18));

        transcriptionModeSpinner = new Spinner(this);
        String[] modeLabels = {"本地 Whisper", "Groq 在线"};
        String[] modeValues = {MODE_LOCAL, MODE_GROQ};
        ArrayAdapter<String> modeAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, modeLabels);
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        transcriptionModeSpinner.setAdapter(modeAdapter);
        transcriptionModeSpinner.setSelection(MODE_GROQ.equals(getTranscriptionMode()) ? 1 : 0);
        transcriptionModeSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                getPreferences().edit()
                        .putString(KEY_TRANSCRIPTION_MODE, modeValues[position])
                        .apply();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        root.addView(transcriptionModeSpinner, withTopMargin(matchWrap(), 8));

        serverUrlInput = new EditText(this);
        serverUrlInput.setHint("服务器地址，例如 http://10.0.2.2:8000");
        serverUrlInput.setSingleLine(true);
        serverUrlInput.setText(getServerBaseUrl());
        root.addView(serverUrlInput, withTopMargin(matchWrap(), 18));

        Button saveServerButton = new Button(this);
        saveServerButton.setText("保存服务器地址");
        saveServerButton.setAllCaps(false);
        saveServerButton.setOnClickListener(v -> {
            savePreferences();
            setStatus("状态：服务器地址已保存");
        });
        root.addView(saveServerButton, withTopMargin(matchWrap(), 10));

        TextView groqLabel = text("Groq 在线转写", 15, 0xFF334155, true);
        root.addView(groqLabel, withTopMargin(matchWrap(), 22));

        groqApiKeyInput = new EditText(this);
        groqApiKeyInput.setHint("Groq API Key");
        groqApiKeyInput.setSingleLine(true);
        groqApiKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        groqApiKeyInput.setText(getGroqApiKey());
        root.addView(groqApiKeyInput, withTopMargin(matchWrap(), 8));

        groqModelSpinner = new Spinner(this);
        String[] groqModels = {"whisper-large-v3-turbo", "whisper-large-v3"};
        ArrayAdapter<String> groqModelAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, groqModels);
        groqModelAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        groqModelSpinner.setAdapter(groqModelAdapter);
        groqModelSpinner.setSelection("whisper-large-v3".equals(getGroqModel()) ? 1 : 0);
        groqModelSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                getPreferences().edit()
                        .putString(KEY_GROQ_MODEL, groqModels[position])
                        .apply();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        root.addView(groqModelSpinner, withTopMargin(matchWrap(), 8));

        Button saveGroqButton = new Button(this);
        saveGroqButton.setText("保存 Groq 设置");
        saveGroqButton.setAllCaps(false);
        saveGroqButton.setOnClickListener(v -> {
            savePreferences();
            setStatus("状态：Groq 设置已保存");
        });
        root.addView(saveGroqButton, withTopMargin(matchWrap(), 10));

        root.addView(subtitle("Groq 在线模式会把录音上传到 Groq 转写，请确认样本数据允许使用外部服务。"), withTopMargin(matchWrap(), 8));

        modelText = new TextView(this);
        modelText.setText("当前本地模型：" + getSelectedModelName());
        modelText.setTextSize(15);
        modelText.setTextColor(0xFF334155);
        root.addView(modelText, withTopMargin(matchWrap(), 22));

        Button pickModelButton = new Button(this);
        pickModelButton.setText("从本机选择模型文件");
        pickModelButton.setAllCaps(false);
        pickModelButton.setOnClickListener(v -> pickModelFile());
        root.addView(pickModelButton, withTopMargin(matchWrap(), 10));

        TextView hint = subtitle("请选择 whisper.cpp 可用的 .bin 或 .gguf 模型文件。选择后会复制到 App 私有目录，后续本地转写都使用这个文件。");
        root.addView(hint, withTopMargin(matchWrap(), 14));

        TextView threadLabel = text("转写线程数", 15, 0xFF334155, true);
        root.addView(threadLabel, withTopMargin(matchWrap(), 22));

        threadSpinner = new Spinner(this);
        String[] threadOptions = {"2", "4", "6", "8"};
        ArrayAdapter<String> threadAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, threadOptions);
        threadAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        threadSpinner.setAdapter(threadAdapter);
        int threadCount = getThreadCount();
        int selectedThreadIndex = 1;
        for (int i = 0; i < threadOptions.length; i++) {
            if (Integer.toString(threadCount).equals(threadOptions[i])) {
                selectedThreadIndex = i;
                break;
            }
        }
        threadSpinner.setSelection(selectedThreadIndex);
        threadSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                getPreferences().edit()
                        .putInt(KEY_THREAD_COUNT, Integer.parseInt(threadOptions[position]))
                        .apply();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        root.addView(threadSpinner, withTopMargin(matchWrap(), 8));

        root.addView(subtitle("线程数不是越高越快。普通手机建议 4，旗舰机可试 6 或 8。"), withTopMargin(matchWrap(), 8));

        contentHost.removeAllViews();
        contentHost.addView(wrapScroll(root));
        setStatus("状态：设置模型和服务器");
    }

    private View sampleView(JSONObject sample) {
        String id = sample.optString("id");

        LinearLayout card = panel();

        LinearLayout header = rowLayout();
        CheckBox checkBox = new CheckBox(this);
        checkBox.setChecked(selectedSampleIds.contains(id));
        checkBox.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                selectedSampleIds.add(id);
            } else {
                selectedSampleIds.remove(id);
            }
            showListPage();
        });
        header.addView(checkBox, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        TextView meta = text(
                displayShortTime(sample.optString("created_at"))
                        + " · " + formatDuration(sampleDurationMs(sample))
                        + " · " + displaySampleLanguage(sample),
                12,
                0xFF64748B,
                false
        );
        titleBlock.addView(text("录音样本", 16, 0xFF111827, true), matchWrap());
        titleBlock.addView(meta, matchWrap());
        header.addView(titleBlock, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        card.addView(header, matchWrap());

        LinearLayout contentRow = rowLayout();
        ImageButton playButton = new ImageButton(this);
        playButton.setImageResource(R.drawable.ic_play);
        playButton.setContentDescription("回放录音");
        playButton.setBackground(boxBackground(0xFFE8F5EC, 0xFFE8F5EC, 22));
        playButton.setColorFilter(0xFF1B7F45);
        playButton.setOnClickListener(v -> playSampleAudio(sample));
        LinearLayout.LayoutParams playParams = new LinearLayout.LayoutParams(dp(44), dp(44));
        playParams.setMargins(0, 0, dp(10), 0);
        contentRow.addView(playButton, playParams);

        TextView content = text(sample.optString("corrected_text"), 16, 0xFF0F172A, false);
        content.setMaxLines(4);
        contentRow.addView(content, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        card.addView(contentRow, withTopMargin(matchWrap(), 10));

        TextView model = text("模型：" + sample.optString("local_model_version", "未记录"), 12, 0xFF64748B, false);
        card.addView(model, withTopMargin(matchWrap(), 8));
        return card;
    }

    private void toggleRecording() {
        if (recording) {
            stopRecording();
        } else {
            startRecording();
        }
    }

    private void startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ensureRecordPermission();
            return;
        }

        stopRecordingIfNeeded();
        audioFile = new File(getExternalFilesDir(null), "recording-" + timestamp() + ".wav");
        recorder = new WavRecorder(audioFile);
        try {
            recorder.start();
            recording = true;
            recordButton.setText("停止录音");
            transcribeButton.setEnabled(false);
            saveSampleButton.setEnabled(false);
            transcriptionId = null;
            detectedLanguage = "";
            correctedTextInput.setText("");
            setStatus("状态：录音中");
        } catch (IOException | RuntimeException e) {
            stopRecordingIfNeeded();
            showError("录音启动失败：" + e.getMessage());
        }
    }

    private void stopRecording() {
        boolean shouldTranscribe = false;
        try {
            recorder.stop();
            setStatus("状态：录音完成 " + audioFile.getName());
            transcribeButton.setEnabled(true);
            shouldTranscribe = true;
        } catch (IOException | RuntimeException e) {
            showError("录音保存失败：" + e.getMessage());
        } finally {
            stopRecordingIfNeeded();
            recordButton.setText("重新录音");
        }
        if (shouldTranscribe) {
            Log.i(TAG, "recording stopped, auto transcription starts, audio=" + audioFile.getAbsolutePath()
                    + ", bytes=" + audioFile.length());
            transcribeAudioLocally();
        }
    }

    private void stopRecordingIfNeeded() {
        if (recorder != null) {
            try {
                recorder.release();
            } catch (RuntimeException ignored) {
            }
            recorder = null;
        }
        recording = false;
    }

    private void transcribeAudioLocally() {
        if (!requireAudio()) {
            return;
        }

        String mode = getTranscriptionMode();
        File modelFile = MODE_LOCAL.equals(mode) ? getSelectedModelFile() : null;
        Log.i(TAG, "transcribe requested, mode=" + mode
                + ", model=" + (modelFile == null ? getActiveTranscriptionModelName() : modelFile.getAbsolutePath())
                + ", audio=" + audioFile.getAbsolutePath()
                + ", language=" + selectedLanguage
                + ", threads=" + getThreadCount());
        runTranscriptionTask(() -> {
            Log.i(TAG, "transcription begin, mode=" + mode);
            LocalWhisperEngine.TranscriptionResult result;
            if (MODE_GROQ.equals(mode)) {
                result = transcribeWithGroq(audioFile);
            } else {
                result = localWhisperEngine.transcribe(modelFile, audioFile, selectedLanguage, getThreadCount());
            }
            String text = result.text;
            text = convertTraditionalToSimplified(text);
            Log.i(TAG, "native transcription end, chars=" + text.length());
            final String finalText = text;
            detectedLanguage = result.detectedLanguage;
            transcriptionId = "local_" + UUID.randomUUID();
            mainHandler.post(() -> {
                correctedTextInput.setText(finalText);
                saveSampleButton.setEnabled(!finalText.trim().isEmpty());
                if (finalText.trim().isEmpty()) {
                    correctedTextInput.setHint("本次没有识别到文字。请检查录音音量、时长，或查看 Logcat 中的 SpeechTuningWhisper 日志。");
                    setStatus("状态：转写完成，但没有识别到文字");
                } else {
                    setStatus("状态：转写完成，请修正文稿并保存样本");
                }
            });
        });
    }

    private void saveCurrentSample() {
        if (!requireAudio()) {
            return;
        }
        String correctedText = correctedTextInput.getText().toString().trim();
        if (correctedText.isEmpty()) {
            toast("请先填写或修正文本");
            return;
        }

        try {
            String id = "sample_" + timestamp();
            File sampleDir = new File(getSamplesDir(), id);
            if (!sampleDir.exists() && !sampleDir.mkdirs()) {
                throw new IOException("无法创建样本目录");
            }
            File savedAudio = new File(sampleDir, audioFile.getName());
            copyFile(audioFile, savedAudio);

            JSONObject sample = new JSONObject();
            sample.put("id", id);
            sample.put("language", selectedLanguage);
            sample.put("detected_language", detectedLanguage == null ? "" : detectedLanguage);
            sample.put("duration_ms", wavDurationMs(savedAudio));
            sample.put("audio_path", savedAudio.getAbsolutePath());
            sample.put("corrected_text", correctedText);
            sample.put("transcription_id", transcriptionId == null ? "" : transcriptionId);
            sample.put("local_model_version", getActiveTranscriptionModelName());
            sample.put("created_at", readableTimestamp());
            sample.put("uploaded", false);

            JSONArray samples = loadSamples();
            samples.put(sample);
            saveSamples(samples);
            setStatus("状态：样本已保存，可到列表页上传");
            toast("样本已保存");
        } catch (Exception e) {
            showError("保存样本失败：" + e.getMessage());
        }
    }

    private void uploadSample(String sampleId) {
        JSONObject sample = findSample(sampleId);
        if (sample == null) {
            showError("未找到样本：" + sampleId);
            return;
        }
        savePreferences();
        runBackgroundTask("样本上传中", () -> {
            uploadSampleInternal(sampleId);
            mainHandler.post(() -> {
                setStatus("状态：样本已上传 " + sampleId);
                showListPage();
            });
        });
    }

    private void uploadSelectedSamples() {
        if (selectedSampleIds.isEmpty()) {
            toast("请先选择样本");
            return;
        }
        savePreferences();
        List<String> ids = new ArrayList<>(selectedSampleIds);
        runBackgroundTask("上传所选样本中", () -> {
            int uploaded = 0;
            for (String id : ids) {
                uploadSampleInternal(id);
                uploaded++;
                int finalUploaded = uploaded;
                mainHandler.post(() -> setStatus("状态：已上传 " + finalUploaded + "/" + ids.size() + " 条所选样本"));
            }
            selectedSampleIds.clear();
            mainHandler.post(() -> {
                setStatus("状态：所选样本上传完成");
                showListPage();
            });
        });
    }

    private void uploadSampleInternal(String sampleId) throws Exception {
        JSONObject sample = findSample(sampleId);
        if (sample == null) {
            throw new IOException("未找到样本：" + sampleId);
        }
        File audio = new File(sample.optString("audio_path"));
        if (!audio.exists() || audio.length() == 0) {
            throw new IOException("音频文件不存在：" + audio.getAbsolutePath());
        }
        MultipartResponse response = postMultipart(
                "/api/samples",
                sample.optString("language"),
                audio,
                sample.optString("corrected_text"),
                sample.optString("transcription_id"),
                sample.optString("local_model_version")
        );
        JSONObject json = new JSONObject(response.body);
        updateSampleUploadState(sampleId, json.optString("sample_id", "unknown"));
    }

    private void playSampleAudio(JSONObject sample) {
        File audio = new File(sample.optString("audio_path"));
        if (!audio.exists()) {
            toast("录音文件不存在");
            return;
        }
        try {
            stopPlayback();
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setDataSource(audio.getAbsolutePath());
            mediaPlayer.setOnCompletionListener(mp -> stopPlayback());
            mediaPlayer.prepare();
            mediaPlayer.start();
            setStatus("状态：正在回放录音");
        } catch (Exception e) {
            stopPlayback();
            showError("回放失败：" + e.getMessage());
        }
    }

    private void stopPlayback() {
        if (mediaPlayer != null) {
            mediaPlayer.release();
            mediaPlayer = null;
        }
    }

    private LocalWhisperEngine.TranscriptionResult transcribeWithGroq(File audio) throws Exception {
        String apiKey = getGroqApiKey();
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("请先到设置页填写 Groq API Key。");
        }
        String model = getGroqModel();
        Log.i(TAG, "groq transcription begin, model=" + model + ", audio=" + audio.getAbsolutePath());
        JSONObject json = postGroqTranscription(audio, model, apiKey);
        String text = json.optString("text", "");
        String language = json.optString("language", "");
        Log.i(TAG, "groq transcription end, chars=" + text.length() + ", language=" + language);
        return new LocalWhisperEngine.TranscriptionResult(text, language);
    }

    private JSONObject postGroqTranscription(File file, String model, String apiKey) throws Exception {
        String boundary = "SpeechTuning-" + UUID.randomUUID();
        URL url = new URL("https://api.groq.com/openai/v1/audio/transcriptions");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(120000);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Authorization", "Bearer " + apiKey);
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        try (OutputStream output = new BufferedOutputStream(connection.getOutputStream())) {
            writeFormField(output, boundary, "model", model);
            writeFormField(output, boundary, "response_format", "verbose_json");
            writeFormField(output, boundary, "temperature", "0");
            writeFileField(output, boundary, "file", file, "audio/wav");
            output.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
        }

        int code = connection.getResponseCode();
        String body = readStream(code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream());
        connection.disconnect();
        if (code < 200 || code >= 300) {
            throw new IOException("Groq HTTP " + code + ": " + body);
        }
        return new JSONObject(body);
    }

    private MultipartResponse postMultipart(String path, String language, File file, String correctedText, String transcriptionId, String modelVersion) throws Exception {
        String boundary = "SpeechTuning-" + UUID.randomUUID();
        URL url = new URL(getServerBaseUrl() + path);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(120000);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        try (OutputStream output = new BufferedOutputStream(connection.getOutputStream())) {
            writeFormField(output, boundary, "language", language);
            writeFormField(output, boundary, "local_model_version", modelVersion);
            writeFormField(output, boundary, "corrected_text", correctedText);
            writeFormField(output, boundary, "transcription_id", transcriptionId == null ? "" : transcriptionId);
            writeFileField(output, boundary, "audio", file, "audio/wav");
            output.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            output.flush();
        }

        int code = connection.getResponseCode();
        String body = readStream(code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream());
        connection.disconnect();
        if (code < 200 || code >= 300) {
            throw new IOException("HTTP " + code + ": " + body);
        }
        return new MultipartResponse(code, body);
    }

    private void pickModelFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_PICK_MODEL);
    }

    private void copySelectedModel(Uri uri) {
        runBackgroundTask("复制模型文件中", () -> {
            String name = sanitizeFileName(queryDisplayName(uri));
            if (!name.toLowerCase(Locale.US).endsWith(".bin") && !name.toLowerCase(Locale.US).endsWith(".gguf")) {
                throw new IOException("请选择 .bin 或 .gguf 模型文件");
            }

            File target = new File(getModelsDir(), name);
            try (InputStream input = getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(target)) {
                if (input == null) {
                    throw new IOException("无法读取模型文件");
                }
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                }
            }

            getPreferences().edit()
                    .putString(KEY_MODEL_PATH, target.getAbsolutePath())
                    .putString(KEY_MODEL_NAME, target.getName())
                    .apply();
            localWhisperEngine.releaseModel();
            localModelVersion = target.getName();
            mainHandler.post(() -> {
                if (modelText != null) {
                    modelText.setText("当前本地模型：" + target.getName());
                }
                setStatus("状态：模型已选择 " + target.getName());
            });
        });
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        }
        return "model-" + timestamp() + ".bin";
    }

    private File getSelectedModelFile() {
        String path = getPreferences().getString(KEY_MODEL_PATH, "");
        if (path.isEmpty()) {
            return null;
        }
        File model = new File(path);
        localModelVersion = model.getName();
        return model;
    }

    private String getSelectedModelName() {
        return getPreferences().getString(KEY_MODEL_NAME, "未选择");
    }

    private int getThreadCount() {
        int value = getPreferences().getInt(KEY_THREAD_COUNT, DEFAULT_THREAD_COUNT);
        if (value < 1) {
            return DEFAULT_THREAD_COUNT;
        }
        return Math.min(value, 8);
    }

    private void installBundledDefaultModelIfNeeded() {
        String selectedPath = getPreferences().getString(KEY_MODEL_PATH, "");
        if (!selectedPath.isEmpty() && new File(selectedPath).exists()) {
            return;
        }

        try {
            String[] bundledModels = getAssets().list("models");
            if (bundledModels == null || bundledModels.length == 0) {
                return;
            }

            String modelName = null;
            for (String candidate : bundledModels) {
                String lower = candidate.toLowerCase(Locale.US);
                if (lower.endsWith(".bin") || lower.endsWith(".gguf")) {
                    modelName = candidate;
                    break;
                }
            }
            if (modelName == null) {
                return;
            }

            File modelDir = getModelsDir();
            if (!modelDir.exists() && !modelDir.mkdirs()) {
                throw new IOException("无法创建模型目录");
            }
            File target = new File(modelDir, modelName);
            if (!target.exists() || target.length() == 0) {
                try (InputStream input = getAssets().open("models/" + modelName);
                     FileOutputStream output = new FileOutputStream(target)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        output.write(buffer, 0, read);
                    }
                }
            }

            getPreferences().edit()
                    .putString(KEY_MODEL_PATH, target.getAbsolutePath())
                    .putString(KEY_MODEL_NAME, target.getName())
                    .apply();
            localModelVersion = target.getName();
        } catch (IOException e) {
            toast("加载默认模型失败：" + e.getMessage());
        }
    }

    private void loadPreferences() {
        localModelVersion = getSelectedModelName();
    }

    private void savePreferences() {
        SharedPreferences.Editor editor = getPreferences().edit();
        if (serverUrlInput != null) {
            editor.putString(KEY_SERVER_URL, normalizeServerUrl(serverUrlInput.getText().toString()));
        }
        if (groqApiKeyInput != null) {
            editor.putString(KEY_GROQ_API_KEY, groqApiKeyInput.getText().toString().trim());
        }
        editor.apply();
    }

    private SharedPreferences getPreferences() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private String getServerBaseUrl() {
        return getPreferences().getString(KEY_SERVER_URL, "http://10.0.2.2:8000");
    }

    private String getTranscriptionMode() {
        return getPreferences().getString(KEY_TRANSCRIPTION_MODE, MODE_LOCAL);
    }

    private String getGroqApiKey() {
        return getPreferences().getString(KEY_GROQ_API_KEY, "");
    }

    private String getGroqModel() {
        return getPreferences().getString(KEY_GROQ_MODEL, DEFAULT_GROQ_MODEL);
    }

    private String getActiveTranscriptionModelName() {
        if (MODE_GROQ.equals(getTranscriptionMode())) {
            return "groq:" + getGroqModel();
        }
        return getSelectedModelName();
    }

    private String normalizeServerUrl(String value) {
        String trimmed = value.trim();
        if (trimmed.endsWith("/")) {
            return trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private JSONArray loadSamples() {
        File file = getSamplesIndexFile();
        if (!file.exists()) {
            return new JSONArray();
        }
        try (FileInputStream input = new FileInputStream(file)) {
            return new JSONArray(readStream(input));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveSamples(JSONArray samples) throws IOException {
        File file = getSamplesIndexFile();
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建样本索引目录");
        }
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(samples.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private JSONObject findSample(String sampleId) {
        JSONArray samples = loadSamples();
        for (int i = 0; i < samples.length(); i++) {
            JSONObject sample = samples.optJSONObject(i);
            if (sample != null && sampleId.equals(sample.optString("id"))) {
                return sample;
            }
        }
        return null;
    }

    private void updateSampleUploadState(String sampleId, String serverSampleId) throws Exception {
        JSONArray samples = loadSamples();
        for (int i = 0; i < samples.length(); i++) {
            JSONObject sample = samples.optJSONObject(i);
            if (sample != null && sampleId.equals(sample.optString("id"))) {
                sample.put("uploaded", true);
                sample.put("server_sample_id", serverSampleId);
                sample.put("uploaded_at", readableTimestamp());
                saveSamples(samples);
                return;
            }
        }
    }

    private void confirmDeleteSample(String sampleId) {
        new AlertDialog.Builder(this)
                .setTitle("删除样本")
                .setMessage("确定删除这个本地样本吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    try {
                        deleteSamplesById(singleIdList(sampleId));
                        selectedSampleIds.remove(sampleId);
                        showListPage();
                        setStatus("状态：样本已删除 " + sampleId);
                    } catch (Exception e) {
                        showError("删除样本失败：" + e.getMessage());
                    }
                })
                .show();
    }

    private void confirmDeleteSelectedSamples() {
        if (selectedSampleIds.isEmpty()) {
            toast("请先选择样本");
            return;
        }
        int count = selectedSampleIds.size();
        new AlertDialog.Builder(this)
                .setTitle("删除所选样本")
                .setMessage("确定删除 " + count + " 条本地样本吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    try {
                        deleteSamplesById(new ArrayList<>(selectedSampleIds));
                        selectedSampleIds.clear();
                        showListPage();
                        setStatus("状态：已删除 " + count + " 条样本");
                    } catch (Exception e) {
                        showError("删除所选样本失败：" + e.getMessage());
                    }
                })
                .show();
    }

    private List<String> singleIdList(String sampleId) {
        List<String> ids = new ArrayList<>();
        ids.add(sampleId);
        return ids;
    }

    private void deleteSamplesById(List<String> sampleIds) throws Exception {
        Set<String> ids = new HashSet<>(sampleIds);
        JSONArray samples = loadSamples();
        JSONArray kept = new JSONArray();
        for (int i = 0; i < samples.length(); i++) {
            JSONObject sample = samples.optJSONObject(i);
            if (sample == null) {
                continue;
            }
            if (ids.contains(sample.optString("id"))) {
                File audio = new File(sample.optString("audio_path"));
                File sampleDir = audio.getParentFile();
                if (sampleDir != null && isInsideDirectory(sampleDir, getSamplesDir())) {
                    deleteRecursively(sampleDir);
                } else if (audio.exists() && isInsideDirectory(audio, getSamplesDir())) {
                    deleteRecursively(audio);
                }
            } else {
                kept.put(sample);
            }
        }
        saveSamples(kept);
    }

    private boolean isInsideDirectory(File file, File parent) throws IOException {
        String filePath = file.getCanonicalPath();
        String parentPath = parent.getCanonicalPath();
        return filePath.equals(parentPath) || filePath.startsWith(parentPath + File.separator);
    }

    private void deleteRecursively(File file) throws IOException {
        if (!file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        if (!file.delete()) {
            throw new IOException("无法删除：" + file.getAbsolutePath());
        }
    }

    private File getSamplesDir() {
        return new File(getFilesDir(), "samples");
    }

    private File getSamplesIndexFile() {
        return new File(getSamplesDir(), "samples.json");
    }

    private File getModelsDir() {
        return new File(getFilesDir(), "models");
    }

    private void ensureRecordPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_RECORD_AUDIO);
        }
    }

    private boolean requireAudio() {
        if (audioFile == null || !audioFile.exists() || audioFile.length() == 0) {
            toast("请先录音");
            return false;
        }
        return true;
    }

    private void runBackgroundTask(String message, ThrowingRunnable runnable) {
        progressBar.setIndeterminate(true);
        setBusy(true, "状态：" + message);
        executor.execute(() -> {
            try {
                runnable.run();
            } catch (Exception e) {
                mainHandler.post(() -> showError(e.getMessage()));
            } finally {
                mainHandler.post(() -> setBusy(false, null));
            }
        });
    }

    private void runTranscriptionTask(ThrowingRunnable runnable) {
        transcriptionStartedAtMs = System.currentTimeMillis();
        setBusy(true, "状态：转写准备中 0%");
        startTranscriptionProgress();
        executor.execute(() -> {
            try {
                Log.i(TAG, "transcription task started");
                mainHandler.post(() -> updateTranscriptionProgress(12, "加载本地模型"));
                runnable.run();
                mainHandler.post(() -> updateTranscriptionProgress(100, "转写完成"));
            } catch (Exception e) {
                Log.e(TAG, "transcription failed", e);
                mainHandler.post(() -> showError(e.getMessage()));
            } finally {
                mainHandler.post(() -> {
                    stopTranscriptionProgress();
                    setBusy(false, null);
                });
            }
        });
    }

    private void startTranscriptionProgress() {
        transcriptionProgress = 0;
        progressBar.setIndeterminate(false);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        progressBar.setVisibility(View.VISIBLE);
        transcriptionProgressRunnable = new Runnable() {
            @Override
            public void run() {
                if (transcriptionProgress < 95) {
                    transcriptionProgress += transcriptionProgress < 35 ? 5 : 2;
                    int capped = Math.min(transcriptionProgress, 95);
                    long elapsedSeconds = Math.max(1, (System.currentTimeMillis() - transcriptionStartedAtMs) / 1000);
                    updateTranscriptionProgress(capped, "本地模型转写中，已用时 " + elapsedSeconds + " 秒");
                    Log.d(TAG, "transcription still running, progress=" + capped + ", elapsedSeconds=" + elapsedSeconds);
                    mainHandler.postDelayed(this, 700);
                } else {
                    long elapsedSeconds = Math.max(1, (System.currentTimeMillis() - transcriptionStartedAtMs) / 1000);
                    setStatus("状态：本地模型仍在转写，已用时 " + elapsedSeconds + " 秒；可在 Logcat 过滤 SpeechTuning 查看详情");
                    Log.d(TAG, "transcription still running at progress cap, elapsedSeconds=" + elapsedSeconds);
                    mainHandler.postDelayed(this, 2000);
                }
            }
        };
        mainHandler.postDelayed(transcriptionProgressRunnable, 500);
    }

    private void updateTranscriptionProgress(int progress, String stage) {
        transcriptionProgress = Math.max(transcriptionProgress, progress);
        progressBar.setProgress(transcriptionProgress);
        setStatus("状态：" + stage + " " + transcriptionProgress + "%");
    }

    private void stopTranscriptionProgress() {
        if (transcriptionProgressRunnable != null) {
            mainHandler.removeCallbacks(transcriptionProgressRunnable);
            transcriptionProgressRunnable = null;
        }
        progressBar.setIndeterminate(true);
    }

    private View tabIndicator(String label, int iconResId) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(0, dp(5), 0, dp(4));

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconResId);
        icon.setColorFilter(0xFF243447);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(24), dp(24));
        root.addView(icon, iconParams);

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(12);
        text.setTextColor(0xFF243447);
        text.setGravity(Gravity.CENTER);
        root.addView(text, matchWrap());
        return root;
    }

    private void setBusy(boolean busy, String message) {
        progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (recordButton != null) {
            recordButton.setEnabled(!busy);
        }
        if (transcribeButton != null) {
            transcribeButton.setEnabled(!busy && audioFile != null && audioFile.exists());
        }
        if (saveSampleButton != null) {
            saveSampleButton.setEnabled(!busy && correctedTextInput != null && correctedTextInput.length() > 0);
        }
        if (message != null) {
            setStatus(message);
        }
    }

    private void writeFormField(OutputStream output, String boundary, String name, String value) throws IOException {
        output.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(value.getBytes(StandardCharsets.UTF_8));
        output.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private void writeFileField(OutputStream output, String boundary, String name, File file, String contentType) throws IOException {
        output.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(("Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + file.getName() + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        output.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        }
        output.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private String readStream(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return output.toString("UTF-8");
        }
    }

    private void copyFile(File source, File target) throws IOException {
        try (BufferedInputStream input = new BufferedInputStream(new FileInputStream(source));
             BufferedOutputStream output = new BufferedOutputStream(new FileOutputStream(target))) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
        }
    }

    private String sanitizeFileName(String name) {
        return name.replace("\\", "_").replace("/", "_");
    }

    private String displayShortTime(String value) {
        if (value == null || value.length() < 16) {
            return value == null ? "" : value;
        }
        if (value.length() >= 16 && value.charAt(4) == '-' && value.charAt(7) == '-') {
            return value.substring(5, 16);
        }
        return value;
    }

    private long sampleDurationMs(JSONObject sample) {
        long duration = sample.optLong("duration_ms", 0);
        if (duration > 0) {
            return duration;
        }
        return wavDurationMs(new File(sample.optString("audio_path")));
    }

    private long wavDurationMs(File file) {
        if (file == null || !file.exists() || file.length() <= 44) {
            return 0;
        }
        long pcmBytes = Math.max(0, file.length() - 44);
        return pcmBytes * 1000L / 32000L;
    }

    private String formatDuration(long durationMs) {
        if (durationMs <= 0) {
            return "未知时长";
        }
        long totalSeconds = Math.max(1, Math.round(durationMs / 1000.0));
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        if (minutes > 0) {
            return String.format(Locale.US, "%d:%02d", minutes, seconds);
        }
        return seconds + "秒";
    }

    private String displaySampleLanguage(JSONObject sample) {
        String language = sample.optString("language", "auto");
        String detected = sample.optString("detected_language", "");
        if ("auto".equals(language)) {
            return detected.isEmpty() ? "AI判断：未知" : "AI判断：" + languageLabel(detected);
        }
        return languageLabel(language);
    }

    private String languageLabel(String code) {
        if (code == null || code.isEmpty()) {
            return "未知";
        }
        switch (code) {
            case "zh":
                return "中文";
            case "en":
                return "英文";
            case "ja":
                return "日文";
            case "ko":
                return "韩文";
            case "fr":
                return "法文";
            case "de":
                return "德文";
            case "es":
                return "西班牙文";
            default:
                return code;
        }
    }

    private LinearLayout rowLayout() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout panel() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(14), dp(12), dp(14), dp(12));
        view.setBackground(boxBackground(0xFFFFFFFF, 0xFFE5E7EB, 8));
        return view;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private TextView pill(String value, int textColor, int fillColor) {
        TextView view = text(value, 12, textColor, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(10), dp(5), dp(10), dp(5));
        view.setBackground(boxBackground(fillColor, fillColor, 20));
        return view;
    }

    private Button primaryButton(String label) {
        Button button = compactButton(label);
        button.setTextColor(0xFFFFFFFF);
        button.setBackground(boxBackground(0xFF1B7F45, 0xFF1B7F45, 8));
        return button;
    }

    private Button dangerButton(String label) {
        Button button = compactButton(label);
        button.setTextColor(0xFFFFFFFF);
        button.setBackground(boxBackground(0xFFB33A3A, 0xFFB33A3A, 8));
        return button;
    }

    private Button compactButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(0xFF1B7F45);
        button.setBackground(boxBackground(0xFFFFFFFF, 0xFFD4E5D8, 8));
        return button;
    }

    private LinearLayout.LayoutParams actionParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(42), 1);
        params.setMargins(dp(3), 0, dp(3), 0);
        return params;
    }

    private GradientDrawable boxBackground(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fillColor);
        drawable.setStroke(dp(1), strokeColor);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private String shortSampleId(String id) {
        if (id == null || id.length() <= 20) {
            return id == null ? "" : id;
        }
        return id.substring(0, 13) + "..." + id.substring(id.length() - 4);
    }

    private TextView title(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(26);
        view.setTextColor(0xFF0F172A);
        return view;
    }

    private TextView subtitle(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(14);
        view.setTextColor(0xFF64748B);
        return view;
    }

    private TextView emptyText(String text) {
        TextView view = subtitle(text);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private LinearLayout pageRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.setPadding(dp(18), dp(18), dp(18), dp(18));
        return root;
    }

    private ScrollView wrapScroll(View view) {
        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(view);
        return scrollView;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams withTopMargin(LinearLayout.LayoutParams params, int topDp) {
        params.topMargin = dp(topDp);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void setStatus(String message) {
        statusText.setText(message);
    }

    private void showError(String message) {
        setStatus("状态：失败 - " + message);
        toast(message);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private String timestamp() {
        return new SimpleDateFormat("yyyyMMddHHmmssSSS", Locale.US).format(new Date());
    }

    private String readableTimestamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    private String convertTraditionalToSimplified(String text) {
        String traditional = "個們這裏裡為與對說時會來後還過讓從進學習語錄聽寫轉換標註樣歸檔傳態應用網絡機選擇設置檔案聲號頁顯示處理測試國產開關閉條無發現問題資料庫長臺灣廣東歡迎體驗雲端後臺訓練優化準確錯誤當前啟動";
        String simplified = "个们这里里为与对说时会来后还过让从进学习语录听写转换标注样归档传态应用网络机选择设置档案声号页显示处理测试国产开关闭条无发现问题资料库长台湾广东欢迎体验云端后台训练优化准确错误当前启动";
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            int index = traditional.indexOf(ch);
            builder.append(index >= 0 ? simplified.charAt(index) : ch);
        }
        return builder.toString();
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class MultipartResponse {
        final int code;
        final String body;

        MultipartResponse(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }
}
