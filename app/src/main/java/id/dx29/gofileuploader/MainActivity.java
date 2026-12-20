package id.dx29.gofileuploader;

import androidx.activity.ComponentActivity;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.*;
import androidx.work.*;
import androidx.lifecycle.Observer;
import java.util.concurrent.TimeUnit;

public class MainActivity extends ComponentActivity {
    private static final int PICK = 101;
    private Uri file;
    private TextView name, status, link;
    private ProgressBar bar;
    private Button copy;
    private Spinner providerSpinner, regionSpinner;
    private EditText tokenInput;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);

        name = findViewById(R.id.fileName);
        status = findViewById(R.id.progressText);
        link = findViewById(R.id.resultLink);
        bar = findViewById(R.id.progress);
        copy = findViewById(R.id.copyLink);
        providerSpinner = findViewById(R.id.providerSpinner);
        regionSpinner = findViewById(R.id.regionSpinner);
        tokenInput = findViewById(R.id.tokenInput);

        providerSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                boolean gofile = "Gofile".equals(providerSpinner.getSelectedItem().toString());
                findViewById(R.id.regionLabel).setVisibility(gofile ? View.VISIBLE : View.GONE);
                regionSpinner.setVisibility(gofile ? View.VISIBLE : View.GONE);
                findViewById(R.id.regionHelp).setVisibility(gofile ? View.VISIBLE : View.GONE);
                tokenInput.setHint(gofile
                    ? "Gofile Account API Token (optional)"
                    : "Buzzheavier Account ID (optional; blank = anonymous)");
                tokenInput.setText(getSharedPreferences("cfg", 0)
                    .getString(gofile ? "gofile_token" : "buzzheavier_account", ""));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        findViewById(R.id.saveToken).setOnClickListener(v -> {
            String key = "Gofile".equals(providerSpinner.getSelectedItem().toString())
                ? "gofile_token" : "buzzheavier_account";
            getSharedPreferences("cfg", 0).edit()
                .putString(key, tokenInput.getText().toString().trim()).apply();
            Toast.makeText(this, "Account credential saved locally", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.pickFile).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, PICK);
        });

        findViewById(R.id.startUpload).setOnClickListener(v -> upload());

        copy.setOnClickListener(v -> {
            ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("Download link", link.getText()));
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK && resultCode == RESULT_OK && data != null) {
            file = data.getData();
            if (file == null) return;
            try {
                getContentResolver().takePersistableUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            name.setText(file.getLastPathSegment());
        }
    }

    private void upload() {
        if (file == null) {
            Toast.makeText(this, "Choose a file first", Toast.LENGTH_SHORT).show();
            return;
        }

        String provider = providerSpinner.getSelectedItem().toString();
        String region = regionSpinner.getSelectedItem().toString();
        String tokenKey = "Gofile".equals(provider) ? "gofile_token" : "buzzheavier_account";
        getSharedPreferences("cfg", 0).edit()
            .putString(tokenKey, tokenInput.getText().toString().trim()).apply();

        Data input = new Data.Builder()
            .putString("uri", file.toString())
            .putString("provider", provider)
            .putString("region", region)
            .build();

        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(UploadWorker.class)
            .setInputData(input)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build();

        bar.setProgress(0);
        link.setText("");
        copy.setVisibility(View.GONE);
        status.setText("Queued…");

        WorkManager manager = WorkManager.getInstance(this);
        manager.enqueue(request);
        manager.getWorkInfoByIdLiveData(request.getId()).observe(this, new Observer<WorkInfo>() {
            @Override public void onChanged(WorkInfo info) {
                if (info == null) return;
                bar.setProgress(info.getProgress().getInt("pct", 0));
                if (info.getState() == WorkInfo.State.ENQUEUED) {
                    status.setText("Queued…");
                } else if (info.getState() == WorkInfo.State.RUNNING) {
                    status.setText(info.getProgress().getInt("pct", 0) + "% • "
                        + info.getProgress().getLong("bps", 0) / 1024 + " KB/s");
                } else if (info.getState() == WorkInfo.State.SUCCEEDED) {
                    status.setText("Upload complete");
                    link.setText(info.getOutputData().getString("url"));
                    copy.setVisibility(View.VISIBLE);
                } else if (info.getState() == WorkInfo.State.FAILED) {
                    status.setText("Failed: " + info.getOutputData().getString("error"));
                } else if (info.getState() == WorkInfo.State.CANCELLED) {
                    status.setText("Cancelled");
                }
            }
        });
    }
}
