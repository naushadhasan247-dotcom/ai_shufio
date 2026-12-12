package com.mera.aistudio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.*;

import java.util.List;

public class SettingsActivity extends Activity {
    private Store store;
    private Spinner provider;
    private EditText key, model, base, token, repo;
    private CheckBox privateRepo;
    private int shown;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        label(box, "⚙️ Settings").setTextSize(22);
        label(box, "AI कंपनी चुनें");
        provider = new Spinner(this);
        provider.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, AiClient.NAMES));
        box.addView(provider);
        key = field(box, "API key", true);
        Button getKey = button(box, "🔗 इस कंपनी की key लें");
        getKey.setOnClickListener(v -> {
            String page = AiClient.KEY_PAGES[shown];
            if (page.isEmpty()) {
                Toast.makeText(this, "इसमें key की ज़रूरत नहीं", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(page)));
            } catch (Exception e) {
                Toast.makeText(this, page, Toast.LENGTH_LONG).show();
            }
        });
        model = field(box, "Model का नाम", false);
        Button list = button(box, "📋 Model list लाओ");
        base = field(box, "Base URL (खाली = default)", false);
        label(box, "\nGitHub");
        token = field(box, "GitHub token", true);
        repo = field(box, "Repository (नाम या user/नाम)", false);
        privateRepo = new CheckBox(this);
        privateRepo.setText("नई repository private बनाओ");
        box.addView(privateRepo);
        Button apply = button(box, "✅ Apply करें");

        shown = store.provider();
        provider.setSelection(shown);
        show(shown);
        token.setText(store.secret("token"));
        repo.setText(store.get("repo"));
        privateRepo.setChecked(store.privateRepo());

        provider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == shown) return;
                save(shown);            // keep what was typed for the previous company
                shown = position;
                show(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        list.setOnClickListener(v -> loadModels(list));
        apply.setOnClickListener(v -> {
            save(shown);
            store.setProvider(shown);
            store.putSecret("token", token.getText().toString());
            store.put("repo", repo.getText().toString());
            store.setPrivateRepo(privateRepo.isChecked());
            Toast.makeText(this, "सेव हो गया", Toast.LENGTH_SHORT).show();
            finish();
        });

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }

    private void show(int p) {
        key.setText(store.secret("key" + p));
        String saved = store.get("model" + p);
        if (saved.isEmpty() && p == AiClient.PUTER) saved = "gpt-5.4-nano";
        if (saved.isEmpty() && p == AiClient.POLLINATIONS) saved = "openai-fast";
        model.setText(saved);
        base.setText(store.get("base" + p));
        base.setHint(AiClient.BASES[p]);
    }

    private void save(int p) {
        store.putSecret("key" + p, key.getText().toString());
        store.put("model" + p, model.getText().toString());
        store.put("base" + p, base.getText().toString());
    }

    private void loadModels(Button button) {
        AiClient client = new AiClient(shown, key.getText().toString(), "", base.getText().toString());
        button.setEnabled(false);
        new Thread(() -> {
            try {
                List<String> models = client.models();
                runOnUiThread(() -> {
                    button.setEnabled(true);
                    if (isFinishing()) return;
                    String[] items = models.toArray(new String[0]);
                    new AlertDialog.Builder(this).setTitle("Model चुनें")
                            .setItems(items, (d, i) -> model.setText(items[i])).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    button.setEnabled(true);
                    Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private TextView label(LinearLayout box, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        box.addView(t);
        return t;
    }

    private EditText field(LinearLayout box, String title, boolean secret) {
        label(box, title);
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        box.addView(e);
        return e;
    }

    private Button button(LinearLayout box, String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        box.addView(b);
        return b;
    }
}
