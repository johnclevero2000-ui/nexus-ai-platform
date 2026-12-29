package com.nexus.os.target;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.nexus.os.test.R;

/**
 * Tienda y bloc de notas de prueba, en otro paquete y otro proceso. La variante imita lo que pasa cuando una aplicación se actualiza:
 * «cambiada» mueve y renombra el botón, «sinboton» lo sustituye por otro. Se recuerda para el siguiente arranque.
 */
public class ShopActivity extends Activity {
    private String variant;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        android.content.SharedPreferences p = getSharedPreferences("tienda", MODE_PRIVATE);
        String asked = getIntent().getStringExtra("variant");
        if (asked != null) p.edit().putString("variant", asked).commit();
        variant = p.getString("variant", "normal");
        if (variant.equals("dibujo")) setContentView(new TargetActivity.Painted(this)); else home();
    }

    private LinearLayout page() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // El panel de NEXUS ocupa la parte de arriba.
        root.setPadding(40, 900, 40, 40);
        setContentView(root);
        return root;
    }

    private TextView text(LinearLayout root, String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(18); root.addView(t); return t; }

    private Button button(LinearLayout root, int id, String s, Runnable r) {
        Button b = new Button(this);
        b.setId(id); b.setText(s); b.setAllCaps(false);
        // Como en una aplicación normal, la pantalla nueva llega después del toque. Con «Notas» no: se cambia dentro del propio toque
        // y Android ya no avisa a nadie de que ocurrió.
        b.setOnClickListener(v -> { if (id == R.id.notes_button) r.run(); else v.post(r); });
        root.addView(b);
        return b;
    }

    private void home() {
        LinearLayout root = page();
        text(root, "Tienda de prueba");
        final EditText field = new EditText(this);
        field.setId(R.id.search_field);
        field.setSingleLine(true);
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setHint(variant.equals("cambiada") ? "Qué producto buscas" : "Buscar producto");
        field.setOnEditorActionListener((v, a, e) -> { results(field.getText().toString()); return true; });
        Runnable search = () -> results(field.getText().toString());
        if (variant.equals("cambiada")) { text(root, "Rebajas de verano"); button(root, R.id.search_button, "Buscar ahora", search); }
        root.addView(field);
        if (variant.equals("sinboton")) button(root, R.id.go_button, "Ir", search);
        else if (!variant.equals("cambiada")) button(root, R.id.search_button, "Buscar", search);
        button(root, R.id.notes_button, "Notas", this::notes);
        button(root, R.id.account_button, "Cuenta", this::account);
    }

    private void results(final String query) {
        View focus = getCurrentFocus();
        if (focus != null) ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focus.getWindowToken(), 0);
        LinearLayout root = page();
        text(root, "Resultados para " + query);
        String[] names = {"Andes", "Costa", "Selva"};
        for (int i = 0; i < 3; i++) {
            final String name = query + " " + names[i];
            final String price = "S/ " + (query.length() * 10 + i);
            LinearLayout row = new LinearLayout(this);
            row.setId(R.id.result_row); row.setOrientation(LinearLayout.VERTICAL); row.setClickable(true); row.setPadding(20, 30, 20, 30);
            text(row, name); text(row, price);
            row.setOnClickListener(v -> v.post(() -> detail(name, price)));
            root.addView(row);
        }
    }

    private void detail(String name, String price) {
        LinearLayout root = page();
        text(root, "Ficha de " + name); text(root, "Precio: " + price); text(root, "Envío a todo el Perú");
        Button cart = new Button(this); cart.setText("Añadir al carrito"); cart.setAllCaps(false); root.addView(cart);
    }

    private void notes() {
        LinearLayout root = page();
        text(root, "Bloc de notas");
        final EditText note = new EditText(this);
        note.setId(R.id.note_field); note.setHint("Nota"); note.setSingleLine(true);
        root.addView(note);
        final TextView status = text(root, "Sin guardar");
        button(root, R.id.save_button, "Guardar", () -> status.setText("Nota guardada: " + note.getText()));
    }

    private void account() {
        LinearLayout root = page();
        text(root, "Tu cuenta");
        EditText secret = new EditText(this);
        secret.setId(R.id.secret_field); secret.setHint("Contraseña");
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(secret);
    }
}
