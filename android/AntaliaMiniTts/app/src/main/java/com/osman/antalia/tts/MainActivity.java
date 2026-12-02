package com.osman.antalia.tts;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.Manifest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.AdapterView;
import android.widget.Spinner;
import android.widget.SeekBar;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends Activity {
    private static final String PREFS = "antalia_settings";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private AntaliaCore engine;
    private TextView status;
    private EditText input;
    private Switch fastMode;
    private RadioGroup threadChoices;
    private Spinner voiceChoices;
    private SeekBar pitchControl;
    private TextView pitchValue;
    private TextToSpeech voicePreviewTts;
    private Button speakButton, stopButton, testButton, shareButton;
    private Switch keepAlive;
    private String results = "";
    private int threads = 4;

    private int dp(int n) { return (int)(n * getResources().getDisplayMetrics().density + .5f); }
    private TextView title(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setPadding(0,dp(14),0,dp(7));
        return t;
    }
    private static byte[] pcm(float[] data) {
        byte[] bytes=new byte[data.length*2];
        for(int i=0;i<data.length;i++) {
            float value = Float.isFinite(data[i]) ? Math.max(-1f,Math.min(1f,data[i])) : 0;
            short sample=(short)Math.round(value*32767);
            bytes[i*2]=(byte)sample;
            bytes[i*2+1]=(byte)(sample>>>8);
        }
        return bytes;
    }
    private void message(String s) { runOnUiThread(() -> status.setText(s)); }
    private void busy(boolean enabled) {
        runOnUiThread(() -> {
            speakButton.setEnabled(!enabled);
            testButton.setEnabled(!enabled);
            stopButton.setEnabled(enabled);
            fastMode.setEnabled(!enabled);
            for(int i=0;i<threadChoices.getChildCount();i++)threadChoices.getChildAt(i).setEnabled(!enabled);
        });
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        engine=AntaliaCore.shared(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        ScrollView scroll=new ScrollView(this);
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18),dp(14),dp(18),dp(20));
        scroll.addView(page);
        page.addView(title("Antalia-2 Mini 1.0.1",24));
        page.addView(title("Çevrimdışı Türkçe seslendirme • Antalia 48 kHz + Clarvia/Pocket 24 kHz • ARM64",14));
        input=new EditText(this);
        input.setSingleLine(false);
        input.setMinLines(4);
        input.setText("Merhaba! Antalia iki Mini Türkçe seslendirme hız testine hoş geldiniz.");
        input.setHint("Okunacak metni yazın");
        page.addView(input,new LinearLayout.LayoutParams(-1,dp(145)));
        LinearLayout controls=new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        speakButton=new Button(this);speakButton.setText("Seslendir");
        stopButton=new Button(this);stopButton.setText("Durdur");stopButton.setEnabled(false);
        controls.addView(speakButton,new LinearLayout.LayoutParams(0,-2,1));
        controls.addView(stopButton,new LinearLayout.LayoutParams(0,-2,1));
        page.addView(controls);
        page.addView(title("Ayarlar",23));
        page.addView(title("Varsayılan sistem TTS sesi",20));
        voiceChoices = new Spinner(this);
        ArrayAdapter<String> voiceAdapter = new ArrayAdapter<>(this,
            android.R.layout.simple_spinner_item, TtsVoiceRegistry.displayNames());
        voiceAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        voiceChoices.setAdapter(voiceAdapter);
        String savedVoice = getSharedPreferences(PREFS,MODE_PRIVATE)
            .getString(TtsVoiceRegistry.PREF_DEFAULT_VOICE, TtsVoiceRegistry.ANTALIA);
        voiceChoices.setSelection(TtsVoiceRegistry.indexOf(savedVoice));
        voiceChoices.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String[] names = TtsVoiceRegistry.androidVoiceNames();
                if (position >= 0 && position < names.length) {
                    getSharedPreferences(PREFS,MODE_PRIVATE).edit()
                        .putString(TtsVoiceRegistry.PREF_DEFAULT_VOICE, names[position]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        page.addView(voiceChoices);
        page.addView(title("Novela/Moon+ gibi voice listesini kullanan okuyucularda Antalia, 10 Clarvia ve 6 Pocket TTS sesi ayrı ayrı görünür. Voice seçmeyen okuyucular burada seçtiğiniz varsayılan sesi kullanır.",13));
        page.addView(title("Pitch",20));
        pitchValue = title("",14);
        page.addView(pitchValue);
        pitchControl = new SeekBar(this);
        pitchControl.setMax(150);
        int pitchPercent = getSharedPreferences(PREFS,MODE_PRIVATE).getInt("pitch_percent",100);
        pitchControl.setProgress(Math.max(0,Math.min(150,pitchPercent-50)));
        pitchValue.setText("Pitch: %" + (pitchControl.getProgress()+50));
        pitchControl.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar,int progress,boolean fromUser) {
                int percent = progress + 50;
                pitchValue.setText("Pitch: %" + percent);
                getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt("pitch_percent",percent).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        page.addView(pitchControl);
        Button voiceTestButton = new Button(this);
        voiceTestButton.setText("Seçili sistem TTS sesini test et");
        page.addView(voiceTestButton);
        voiceTestButton.setOnClickListener(v -> testSelectedSystemVoice());
        fastMode=new Switch(this);
        fastMode.setText("Hızlı mod (4 sentez adımı)");
        fastMode.setTextSize(18);
        fastMode.setChecked(getSharedPreferences(PREFS,MODE_PRIVATE).getBoolean("fast",true));
        fastMode.setOnCheckedChangeListener((v,yes) -> getSharedPreferences(PREFS,MODE_PRIVATE).edit().putBoolean("fast",yes).apply());
        page.addView(fastMode);
        page.addView(title("8 adım daha doğal olabilir; 4 adım daha hızlıdır. Aynı flow grafiği farklı sayıda çalıştırılır.",13));
        page.addView(title("İşlemci iş parçacıkları",20));
        threadChoices=new RadioGroup(this);
        threadChoices.setOrientation(RadioGroup.HORIZONTAL);
        threads=getSharedPreferences(PREFS,MODE_PRIVATE).getInt("threads",4);
        for(int n:new int[]{1,2,4}) {
            RadioButton rb=new RadioButton(this);
            rb.setId(View.generateViewId());
            rb.setText(String.valueOf(n));
            rb.setTag(n);
            rb.setPadding(dp(9),0,dp(9),0);
            threadChoices.addView(rb,new RadioGroup.LayoutParams(0,-2,1));
            if(threads==n) rb.setChecked(true);
        }
        threadChoices.setOnCheckedChangeListener((group,checkedId) -> {
            View selected=group.findViewById(checkedId);
            if(selected!=null && selected.getTag() instanceof Integer) {
                threads=(Integer)selected.getTag();
                getSharedPreferences(PREFS,MODE_PRIVATE).edit().putInt("threads",threads).apply();
            }
        });
        page.addView(threadChoices);
        page.addView(title("Bu telefonda "+Runtime.getRuntime().availableProcessors()+" işlemci çekirdeği var. Daha çok iş parçacığı her zaman daha hızlı olmayabilir.",13));
        page.addView(title("Arka plan · Termux yöntemi",23));
        keepAlive = new Switch(this);
        keepAlive.setText("Ekran kapalıyken TTS motorunu hazır tut");
        keepAlive.setTextSize(18);
        keepAlive.setChecked(AntaliaBackgroundService.isGuardEnabled(this));
        page.addView(keepAlive);
        page.addView(title("Termux gibi kalıcı bildirim + işlemci WakeLock kullanır. Açıkken pil tüketimi artabilir. Sistem uygulamayı yine de durdurabilir.",13));
        Button battery = new Button(this);
        battery.setText("Tecno / Android pil yönetimi");
        page.addView(battery);
        battery.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception unavailable) {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
            }
        });
        Button diagnostics = new Button(this);
        diagnostics.setText("Son TTS tanılama kaydını paylaş");
        page.addView(diagnostics);
        page.addView(title("Kayıt en fazla yaklaşık 128 KB tutulur. Kitap/metin içeriği kaydedilmez; yalnız son yaşam döngüsü, süre, ONNX aşaması ve sonuç bilgileri paylaşılır.",13));
        diagnostics.setOnClickListener(v -> {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT, AntaliaDiagnostics.snapshot(this));
            startActivity(Intent.createChooser(send, "Antalia tanılamasını paylaş"));
        });
        final boolean[] syncingToggle = {false};
        keepAlive.setOnCheckedChangeListener((button, enabled) -> {
            if (syncingToggle[0]) return;
            AntaliaBackgroundService.setGuardEnabled(this, enabled);
            try {
                Intent cmd = AntaliaBackgroundService.command(this, enabled
                    ? AntaliaBackgroundService.ACTION_GUARD_ON
                    : AntaliaBackgroundService.ACTION_GUARD_OFF);
                if (enabled) {
                    startForegroundService(cmd);   // user is in a visible Activity
                    requestNotificationPermission();
                    message("Arka plan koruması açık. Bildirimden kapatabilirsiniz.");
                } else {
                    startService(cmd);
                    message("Arka plan koruması kapalı.");
                }
            } catch (Exception error) {
                AntaliaBackgroundService.setGuardEnabled(this, !enabled);
                syncingToggle[0] = true;
                keepAlive.setChecked(!enabled);
                syncingToggle[0] = false;
                AntaliaDiagnostics.exception(this, "ui_guard_toggle_error",
                    "enabled=" + enabled, error);
                message("Arka plan servisi başlatılamadı: " + error.getMessage());
            }
        });
        page.addView(title("Hız testi",23));
        page.addView(title("Seçili ses motorunu ölçer: Antalia için 4/8 adım, Pocket ve Clarvia için 1/2/4 iş parçacığı. İlk PCM, toplam süre ve RTF. Test sırasında ekranı açık tutun.",14));
        testButton=new Button(this);testButton.setText("Hız testini başlat");
        shareButton=new Button(this);shareButton.setText("Sonuçları paylaş");shareButton.setEnabled(false);
        page.addView(testButton);
        page.addView(shareButton);
        status=title("Hazır. İlk seslendirmede modeller hazırlanır.",14);
        page.addView(status);
        page.addView(title("Antalia-2 Mini 1.0.1 · PatientDesk AI · Apache-2.0 · çıkarım ONNX Runtime · geliştirme Sherpa-ONNX forkunda.",12));
        setContentView(scroll);
        restorePersistentGuard();
        speakButton.setOnClickListener(v -> speak());
        stopButton.setOnClickListener(v -> stopPlayback());
        testButton.setOnClickListener(v -> benchmark());
        shareButton.setOnClickListener(v -> {
            Intent send=new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_TEXT,results);
            startActivity(Intent.createChooser(send,"Hız testini paylaş"));
        });
        // Start loading selected models immediately while the user reads/enters text.
        // Uses the same serial worker as Speak/Benchmark and the process-wide core.
        final int warmSteps = fastMode.isChecked() ? 4 : 8;
        final int warmThreads = threads;
        worker.execute(() -> {
            try {
                String voice = getSharedPreferences(PREFS,MODE_PRIVATE).getString(TtsVoiceRegistry.PREF_DEFAULT_VOICE,TtsVoiceRegistry.ANTALIA);
                if (TtsVoiceRegistry.isPocket(voice)) PocketCore.shared(this).prepare(warmThreads);
                else if (TtsVoiceRegistry.isClarvia(voice)) ClarviaCore.shared(this).prepare(warmThreads);
                else engine.prepare(warmSteps, warmThreads);
                message("Motor hazır. Seslendirmeye başlayabilirsiniz.");
            } catch (Exception e) {
                message("Motor hazırlama hatası: " + e.getMessage());
            }
        });
    }
    private void restorePersistentGuard() {
        if (!AntaliaBackgroundService.isGuardEnabled(this)) return;
        try {
            startForegroundService(AntaliaBackgroundService.command(this,
                AntaliaBackgroundService.ACTION_GUARD_ON));
            requestNotificationPermission();
            AntaliaDiagnostics.event(this, "ui_guard_restored", "persistedGuard=true");
            message("Arka plan koruması önceki ayardan otomatik açıldı.");
        } catch (Exception error) {
            AntaliaDiagnostics.exception(this, "ui_guard_restore_error",
                "persistedGuard=true", error);
            message("Arka plan koruması kayıtlı, fakat servis şimdi başlatılamadı: "
                + error.getMessage());
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 77);
    }

    private void stopPlayback() {
        cancelled.set(true);
        // Preview AudioTrack belongs to the long-running service, not this Activity.
        try {
            startService(AntaliaBackgroundService.command(this,
                AntaliaBackgroundService.ACTION_STOP_READ));
            message("Okuma durduruluyor.");
            stopButton.setEnabled(false);
        } catch (Exception e) {
            message("Durdurulamadı: " + e.getMessage());
        }
    }

    private float selectedPitch() {
        return Math.max(0.5f, Math.min(2.0f,
            getSharedPreferences(PREFS,MODE_PRIVATE).getInt("pitch_percent",100) / 100f));
    }

    private String selectedVoiceName() {
        int position = voiceChoices == null ? 0 : voiceChoices.getSelectedItemPosition();
        String[] names = TtsVoiceRegistry.androidVoiceNames();
        return position >= 0 && position < names.length ? names[position] : TtsVoiceRegistry.ANTALIA;
    }

    private void testSelectedSystemVoice() {
        final String requested = selectedVoiceName();
        if (voicePreviewTts != null) {
            try { voicePreviewTts.stop(); voicePreviewTts.shutdown(); } catch (Exception ignored) {}
            voicePreviewTts = null;
        }
        message("Sistem TTS testi hazırlanıyor: " + requested);
        voicePreviewTts = new TextToSpeech(this, statusCode -> {
            if (statusCode != TextToSpeech.SUCCESS || voicePreviewTts == null) {
                message("Sistem TTS başlatılamadı.");
                return;
            }
            Voice chosen = null;
            if (voicePreviewTts.getVoices() != null) {
                for (Voice voice : voicePreviewTts.getVoices()) {
                    if (requested.equals(voice.getName())) { chosen = voice; break; }
                }
            }
            if (chosen == null) {
                message("Seçili voice Android listesinde bulunamadı: " + requested);
                return;
            }
            int set = voicePreviewTts.setVoice(chosen);
            voicePreviewTts.setPitch(selectedPitch());
            int speak = set == TextToSpeech.SUCCESS
                ? voicePreviewTts.speak("Merhaba, seçtiğiniz Türkçe ses sağlıklı çalışıyor.",
                    TextToSpeech.QUEUE_FLUSH, null, "antalia-voice-preview")
                : TextToSpeech.ERROR;
            message(speak == TextToSpeech.SUCCESS
                ? "Sistem TTS testi başladı: " + requested
                : "Sistem TTS testi başlatılamadı: " + requested);
        }, getPackageName());
    }

    private void speak() {
        String speech = input.getText().toString();
        if (speech.trim().isEmpty()) { message("Lütfen metin girin."); return; }
        Intent cmd = AntaliaBackgroundService.command(this, AntaliaBackgroundService.ACTION_READ);
        cmd.putExtra(AntaliaBackgroundService.EXTRA_TEXT, speech);
        cmd.putExtra(AntaliaBackgroundService.EXTRA_STEPS, fastMode.isChecked() ? 4 : 8);
        cmd.putExtra(AntaliaBackgroundService.EXTRA_THREADS, threads);
        cmd.putExtra(AntaliaBackgroundService.EXTRA_VOICE, selectedVoiceName());
        cmd.putExtra(AntaliaBackgroundService.EXTRA_PITCH, selectedPitch());
        try {
            startForegroundService(cmd); // visible/user-initiated; no background-start bypass
            requestNotificationPermission();
            stopButton.setEnabled(true);
            message("Seslendirme arka plan servisinde başladı. Ekranı kapatabilirsiniz.");
        } catch (Exception e) {
            message("Seslendirme başlatılamadı: " + e.getMessage());
        }
    }

    private void benchmark() {
        cancelled.set(false);
        busy(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String sample="Merhaba, bugün hava güzel. Türkçe seslendirme hızını ölçüyoruz.";
        final String voice=selectedVoiceName();
        final boolean pocket=TtsVoiceRegistry.isPocket(voice), clarvia=TtsVoiceRegistry.isClarvia(voice);
        worker.execute(() -> {
            StringBuilder report=new StringBuilder((pocket?"Pocket TTS TR INT8":clarvia?"Clarvia Tiny":"Antalia-2 Mini 1.0.1")+" ARM64 hız testi · "+voice+"\n");
            try {
                if(pocket||clarvia){
                    for(int n:new int[]{1,2,4}){
                        if(cancelled.get())break;
                        message("Test: "+voice+" · "+n+" iş parçacığı");
                        PocketCore pc=pocket?PocketCore.shared(this):null;
                        ClarviaCore cc=clarvia?ClarviaCore.shared(this):null;
                        long init=SystemClock.elapsedRealtimeNanos();
                        if(pocket)pc.prepare(n);else cc.prepare(n);
                        double initSec=(SystemClock.elapsedRealtimeNanos()-init)/1e9;
                        // Warm the selected speaker before timed synthesis.
                        if(pocket)pc.speak("Merhaba.",voice,1f,1f,n,cancelled,audio->!cancelled.get());
                        else cc.speak("Merhaba.",voice,1f,0f,1f,n,cancelled,audio->!cancelled.get());
                        if(cancelled.get())break;
                        final long start=SystemClock.elapsedRealtimeNanos();final long[] first={-1},samples={0};
                        PocketCore.AudioSink sink=audio->{if(first[0]<0)first[0]=SystemClock.elapsedRealtimeNanos();samples[0]+=audio.length;return !cancelled.get();};
                        if(pocket)pc.speak(sample,voice,1f,1f,n,cancelled,sink);
                        else cc.speak(sample,voice,1f,0f,1f,n,cancelled,sink::deliver);
                        double total=(SystemClock.elapsedRealtimeNanos()-start)/1e9,duration=samples[0]/24000.0;
                        report.append(String.format(Locale.ROOT,"%d iş: ilk ses %.3f sn · toplam %.3f sn · RTF %.3f · hazırlık %.3f sn\n",n,first[0]<0?Double.NaN:(first[0]-start)/1e9,total,duration>0?total/duration:Double.NaN,initSec));
                        report.append("    ").append(pocket?pc.lastProfile():cc.lastProfile()).append("\n");
                    }
                } else for(int steps:new int[]{8,4})for(int n:new int[]{1,4}) {
                    if(cancelled.get())break;
                    // Prepare before timing to measure real synthesis rather than repeatedly
                    // reopening all ONNX graphs during the same benchmark.
                    engine.prepare(steps,n);
                    final long start=SystemClock.elapsedRealtimeNanos();
                    final long[] first={-1},samples={0};
                    message("Test: "+steps+" adım · "+n+" iş parçacığı");
                    engine.speak(sample,steps,n,.95f,cancelled,audio -> {
                        if(first[0]<0)first[0]=SystemClock.elapsedRealtimeNanos();
                        samples[0]+=audio.length;
                        return !cancelled.get();
                    });
                    double total=(SystemClock.elapsedRealtimeNanos()-start)/1e9;
                    double firstSec=first[0]<0?Double.NaN:(first[0]-start)/1e9;
                    double duration=samples[0]/(double)AntaliaCore.RATE;
                    report.append(String.format(Locale.ROOT,
                        "%d adım / %d iş: ilk ses %.3f sn · toplam %.3f sn · RTF %.3f\n",
                        steps,n,firstSec,total,duration>0?total/duration:Double.NaN));
                    report.append("    ").append(engine.lastProfile()).append("\n");
                }
                results=report.toString();
                message(results);
                runOnUiThread(()->shareButton.setEnabled(!cancelled.get()));
            } catch(Exception e) {message("Hız testi hatası: "+e.getMessage());}
            finally{
                runOnUiThread(()->getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
                busy(false);
            }
        });
    }
    @Override public void onDestroy() {
        cancelled.set(true);worker.shutdownNow();
        if (voicePreviewTts != null) {
            try { voicePreviewTts.stop(); voicePreviewTts.shutdown(); } catch (Exception ignored) {}
            voicePreviewTts = null;
        }
        // The shared engines also serve the Android system TTS service.
        super.onDestroy();
    }
}
