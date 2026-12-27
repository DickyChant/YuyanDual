package com.yuyan.imemodule.ui.fragment

import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.yuyan.imemodule.R
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.keyboard.KeyboardManager
import com.yuyan.imemodule.manager.InputModeSwitcherManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.DoublePinyinSchemaMode
import com.yuyan.imemodule.ui.fragment.base.ManagedPreferenceFragment
import com.yuyan.imemodule.utils.KeyboardLoaderUtil
import com.yuyan.imemodule.view.preference.ManagedPreference
import com.yuyan.imemodule.view.widget.withLoadingDialog
import com.yuyan.inputmethod.RimeEngine
import com.yuyan.inputmethod.RimeSchemaRegistry
import com.yuyan.inputmethod.core.Kernel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class InputSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().input) {

    private val chineseFanTi = AppPrefs.getInstance().input.chineseFanTi
    private val emojiInput = AppPrefs.getInstance().input.emojiInput
    private val doublePYSchemaMode = AppPrefs.getInstance().input.doublePYSchemaMode

    private lateinit var importRimeZipLauncher: ActivityResultLauncher<String>

    private val switchKeyListener = ManagedPreference.OnChangeListener<Boolean> { _, _ ->
        Kernel.nativeUpdateImeOption()
    }
    private val schemaModeListener = ManagedPreference.OnChangeListener<DoublePinyinSchemaMode> { _, doublePYSchemaMode ->
        val doublePYSchema = CustomConstant.SCHEMA_ZH_DOUBLE_FLYPY + doublePYSchemaMode
        val inputMode = 0x1000 or InputModeSwitcherManager.MASK_LANGUAGE_CN or InputModeSwitcherManager.MASK_CASE_UPPER
        AppPrefs.getInstance().internal.inputMethodPinyinMode.setValue(inputMode)
        AppPrefs.getInstance().internal.pinyinModeRime.setValue(doublePYSchema)
        Kernel.initImeSchema(doublePYSchema)
        // 双拼辅助功能,需刷新键盘
        KeyboardLoaderUtil.instance.clearKeyboardMap()
        KeyboardManager.instance.clearKeyboard()
        InputModeSwitcherManager.saveInputMode(inputMode)
        KeyboardManager.instance.switchKeyboard(InputModeSwitcherManager.skbImeLayout)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        importRimeZipLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = requireContext()
            lifecycleScope.withLoadingDialog(ctx) {
                val result = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        val stream = ctx.contentResolver.openInputStream(uri)
                            ?: error("Cannot open selected archive")
                        stream.use { RimeSchemaRegistry.importSchemaZip(it) }
                        RimeEngine.deploy(fullCheck = true)
                    }
                }
                withContext(Dispatchers.Main) {
                    result.onSuccess {
                        Toast.makeText(ctx, R.string.rime_deploy_success, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(
                            ctx,
                            ctx.getString(R.string.rime_deploy_failed, err.message ?: err.javaClass.simpleName),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val ctx = requireContext()

        val managePref = Preference(ctx).apply {
            setTitle(R.string.rime_schema_manage)
            setSummary(R.string.rime_schema_manage_tips)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                showRimeSchemaManagerDialog()
                true
            }
        }
        screen.addPreference(managePref)

        val importPref = Preference(ctx).apply {
            setTitle(R.string.rime_import_zip)
            setSummary(R.string.rime_import_zip_tips)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                importRimeZipLauncher.launch("application/zip")
                true
            }
        }
        screen.addPreference(importPref)

        val deployPref = Preference(ctx).apply {
            setTitle(R.string.rime_deploy_now)
            summary = "${ctx.getString(R.string.rime_deploy_now_tips)}\n${ctx.getString(R.string.rime_dir_path_tips, CustomConstant.RIME_DICT_PATH)}"
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                deployRimeNow()
                true
            }
        }
        screen.addPreference(deployPref)
    }

    private fun showRimeSchemaManagerDialog() {
        val ctx = requireContext()
        val extraSchemas = RimeSchemaRegistry.discoverExtraSchemas()
        if (extraSchemas.isEmpty()) {
            Toast.makeText(
                ctx,
                ctx.getString(R.string.rime_dir_path_tips, CustomConstant.RIME_DICT_PATH),
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val enabledSet = RimeSchemaRegistry.getEnabledExtraSchemaIds().toMutableSet()
        val labels = extraSchemas.map { "${it.name} (${it.id})" }.toTypedArray()
        val checked = BooleanArray(extraSchemas.size) { i -> extraSchemas[i].id in enabledSet }

        AlertDialog.Builder(ctx)
            .setTitle(R.string.rime_schema_manage)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                val id = extraSchemas[which].id
                if (isChecked) enabledSet.add(id) else enabledSet.remove(id)
            }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val ordered = extraSchemas.map { it.id }.filter { it in enabledSet }
                RimeSchemaRegistry.setEnabledExtraSchemaIds(ordered)
                Toast.makeText(ctx, R.string.rime_deploy_success, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deployRimeNow() {
        val ctx = requireContext()
        lifecycleScope.withLoadingDialog(ctx) {
            val result = withContext(NonCancellable + Dispatchers.IO) {
                runCatching {
                    RimeSchemaRegistry.syncDefaultCustomYaml()
                    RimeEngine.deploy(fullCheck = true)
                }
            }
            withContext(Dispatchers.Main) {
                result.onSuccess {
                    Toast.makeText(ctx, R.string.rime_deploy_success, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(
                        ctx,
                        ctx.getString(R.string.rime_deploy_failed, err.message ?: err.javaClass.simpleName),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        chineseFanTi.registerOnChangeListener(switchKeyListener)
        emojiInput.registerOnChangeListener(switchKeyListener)
        doublePYSchemaMode.registerOnChangeListener(schemaModeListener)
    }

    override fun onStop() {
        super.onStop()
        chineseFanTi.unregisterOnChangeListener(switchKeyListener)
        emojiInput.unregisterOnChangeListener(switchKeyListener)
        doublePYSchemaMode.unregisterOnChangeListener(schemaModeListener)
    }
}
