package com.earthpanda.acgtv

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope

class SettingsFragment : Fragment(), TvPage {
    private var check: View? = null
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ui = NovelUi(requireContext())
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.pt(56), ui.pt(48), ui.pt(56), ui.pt(48))
            addView(ui.label("设置", 36f))
            addView(ui.label("ACGTV · ${BuildConfig.VERSION_NAME}", 20f, ui.muted),
                LinearLayout.LayoutParams(-1, ui.pt(64)))
            check = ui.button("检查更新", primary = true, subtle = true) {
                AppUpdater.checkAndPrompt(requireActivity(), viewLifecycleOwner.lifecycleScope, AppUpdater.REPOSITORY)
            }.apply {
                setOnKeyListener { _, key, event ->
                    if (key == android.view.KeyEvent.KEYCODE_DPAD_LEFT && event.action == android.view.KeyEvent.ACTION_DOWN) {
                        (activity as? MainActivity)?.focusSidebar(); true
                    } else key in listOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN)
                }
            }
            addView(check, LinearLayout.LayoutParams(ui.pt(230), ui.pt(60)).apply { topMargin = ui.pt(24) })
        }
    }
    override fun focusContent() { check?.requestFocus() }
    override fun onDestroyView() { check = null; super.onDestroyView() }
}
