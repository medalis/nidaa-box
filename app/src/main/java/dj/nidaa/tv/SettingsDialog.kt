package dj.nidaa.tv

import android.app.AlertDialog
import android.os.Build
import android.view.LayoutInflater
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.WebViewCompat

/** Menu de réglages « secret » de l'installateur, entièrement navigable au D-pad. */
class SettingsDialog(private val activity: MainActivity) {

    private var dialog: AlertDialog? = null

    val isShowing: Boolean get() = dialog?.isShowing == true

    fun show() {
        if (isShowing || activity.isFinishing) return

        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_settings, null)
        val urlField = view.findViewById<EditText>(R.id.settings_url)
        val saveButton = view.findViewById<Button>(R.id.settings_save_url)
        val resetButton = view.findViewById<Button>(R.id.settings_reset_url)
        val reloadButton = view.findViewById<Button>(R.id.settings_reload)
        val clearButton = view.findViewById<Button>(R.id.settings_clear)
        val autostartSwitch = view.findViewById<Switch>(R.id.settings_autostart)
        val versionText = view.findViewById<TextView>(R.id.settings_version)
        val quitButton = view.findViewById<Button>(R.id.settings_quit)
        val closeButton = view.findViewById<Button>(R.id.settings_close)

        val created = AlertDialog.Builder(activity, R.style.Theme_Nidaa_Dialog)
            .setTitle(R.string.settings_title)
            .setView(view)
            .setCancelable(true) // la touche BACK ferme le menu
            .create()
        dialog = created

        // Adresse non modifiable depuis l'écran (tout se règle dans le back-office) : champ et boutons masqués.
        urlField.setText(Prefs.screenUrl(activity))
        urlField.isEnabled = false
        saveButton.visibility = android.view.View.GONE
        resetButton.visibility = android.view.View.GONE

        fun saveUrl() {
            val url = urlField.text.toString().trim()
            if (!Prefs.isValidUrl(url)) {
                Toast.makeText(activity, R.string.settings_url_invalid, Toast.LENGTH_LONG).show()
                return
            }
            Prefs.setScreenUrl(activity, url)
            Toast.makeText(activity, R.string.settings_url_saved, Toast.LENGTH_SHORT).show()
            created.dismiss()
            activity.loadScreen()
        }

        urlField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveUrl()
                true
            } else {
                false
            }
        }
        saveButton.setOnClickListener { saveUrl() }
        resetButton.setOnClickListener {
            Prefs.resetScreenUrl(activity)
            // Adresse non modifiable depuis l'écran (tout se règle dans le back-office) : champ et boutons masqués.
        urlField.setText(Prefs.screenUrl(activity))
        urlField.isEnabled = false
        saveButton.visibility = android.view.View.GONE
        resetButton.visibility = android.view.View.GONE
        }
        // Mode autonome : import d'une clé USB (boutons ajoutés sous « Recharger »)
        (reloadButton.parent as? android.widget.LinearLayout)?.let { parent ->
            val at = parent.indexOfChild(reloadButton) + 1
            val importButton = Button(activity).apply {
                setText(R.string.settings_import_usb)
                setOnClickListener {
                    created.dismiss()
                    activity.importFromUsb(interactive = true)
                }
            }
            parent.addView(importButton, at, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            var pos = at + 1
            fun addBtn(label: String, onClick: () -> Unit) {
                val b = Button(activity).apply {
                    text = label
                    setOnClickListener { created.dismiss(); onClick() }
                }
                parent.addView(b, pos++, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
            addBtn("Mettre à jour par internet") { activity.updateFromInternet() }
            // Thème et mise en page choisis directement sur la box (priorité sur la clé USB / le back-office)
            for ((key, title) in listOf("theme" to "Thème de l'écran", "layout" to "Mise en page")) {
                val options = if (key == "theme") THEMES else LAYOUTS
                val cur = activity.localLook(key)
                val curName = options.firstOrNull { it.first == cur }?.second ?: "réglage du back-office"
                val b = Button(activity).apply {
                    text = "$title : $curName"
                    setOnClickListener {
                        created.dismiss()
                        val labels = (listOf("Réglage du back-office") + options.map { it.second }).toTypedArray()
                        val checked = options.indexOfFirst { it.first == cur }.let { if (it < 0) 0 else it + 1 }
                        AlertDialog.Builder(activity, R.style.Theme_Nidaa_Dialog)
                            .setTitle(title)
                            .setSingleChoiceItems(labels, checked) { d2, which ->
                                d2.dismiss()
                                val v = if (which == 0) null else options[which - 1].first
                                activity.setLocalLook(key, v)
                                Toast.makeText(activity, if (v == null) "Réglage du back-office rétabli" else "${labels[which]} appliqué", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                }
                parent.addView(b, pos++, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
            if (OnlineUpdate.hasDownloadedScreen(activity)) {
                addBtn("Revenir à l'écran d'origine (version de l'APK)") { activity.resetDownloadedScreen() }
            }
            if (!activity.canReadUsbDirectly()) {
                val accessButton = Button(activity).apply {
                    setText(R.string.settings_usb_access)
                    setOnClickListener {
                        created.dismiss()
                        activity.openAllFilesAccess()
                    }
                }
                parent.addView(accessButton, pos, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
        }
        reloadButton.setOnClickListener {
            created.dismiss()
            activity.loadScreen()
        }
        clearButton.setOnClickListener {
            AlertDialog.Builder(activity, R.style.Theme_Nidaa_Dialog)
                .setTitle(R.string.clear_confirm_title)
                .setMessage(R.string.clear_confirm_message)
                .setNegativeButton(R.string.clear_confirm_no, null)
                .setPositiveButton(R.string.clear_confirm_yes) { _, _ ->
                    created.dismiss()
                    activity.clearDataAndReload()
                }
                .show()
        }

        autostartSwitch.isChecked = Prefs.autostart(activity)
        autostartSwitch.setOnCheckedChangeListener { _, checked -> Prefs.setAutostart(activity, checked) }

        val detectedWebView: String? = try {
            WebViewCompat.getCurrentWebViewPackage(activity)?.versionName
        } catch (e: Exception) {
            null
        }
        val webViewVersion = detectedWebView ?: activity.getString(R.string.settings_webview_unknown)
        versionText.text = activity.getString(
            R.string.settings_version,
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
            webViewVersion,
            Build.VERSION.RELEASE ?: "?",
        )

        quitButton.setOnClickListener {
            created.dismiss()
            activity.quit()
        }
        closeButton.setOnClickListener { created.dismiss() }

        created.setOnDismissListener {
            dialog = null
            activity.onSettingsClosed()
        }
        created.show()
        // Focus initial sur « Recharger » : évite d'ouvrir le clavier virtuel d'emblée.
        reloadButton.requestFocus()
    }

    companion object {
        val THEMES = listOf(
            "nuit" to "Nuit", "ivoire" to "Ivoire", "emeraude" to "Émeraude", "bordeaux" to "Bordeaux", "sable" to "Sable",
            "ottoman" to "Ottoman", "onyx" to "Onyx", "lapis" to "Lapis", "amethyste" to "Améthyste", "marbre" to "Marbre",
        )
        val LAYOUTS = listOf(
            "nour" to "Nour", "nourbix" to "Nour Bix", "grande" to "Grande mosquée", "coupole" to "Coupole",
            "mihrab" to "Mihrab", "calligraphie" to "Calligraphie", "frise" to "Frise lumineuse",
        )
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }
}
