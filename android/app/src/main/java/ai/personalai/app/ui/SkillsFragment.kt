package ai.personalai.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import ai.personalai.app.databinding.FragmentSkillsBinding
import ai.personalai.app.net.Api
import org.json.JSONArray
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * Skills — capability list straight from the server (/api/capabilities).
 * No fake entries: if the server is offline, the error is shown as-is.
 */
class SkillsFragment : Fragment() {

    companion object {
        fun newInstance() = SkillsFragment()
    }

    private var _b: FragmentSkillsBinding? = null
    private val b get() = _b!!
    private var adapter: SkillsAdapter? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _b = FragmentSkillsBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val a = SkillsAdapter()
        adapter = a
        b.list.layoutManager = LinearLayoutManager(requireContext())
        b.list.adapter = a

        b.btnRefresh.setOnClickListener { load() }
        load()
    }

    private fun load() {
        b.progress.visibility = View.VISIBLE
        b.empty.visibility = View.GONE
        thread {
            try {
                val o = runBlocking { Api.getObj("/api/capabilities") }
                val arr: JSONArray = when {
                    o.has("capabilities") -> o.optJSONArray("capabilities")
                        ?: JSONArray()
                    o.has("results") ->
                        o.optJSONArray("results") ?: JSONArray()
                    else -> JSONArray()
                }
                val items = (0 until arr.length()).map { i ->
                    val c = arr.getJSONObject(i)
                    val tags = when (val t = c.opt("tags")) {
                        is JSONArray -> (0 until t.length()).joinToString("  ") { t.getString(it) }
                        else -> c.optString("tags")
                    }
                    SkillItem(
                        name = c.optString("name"),
                        version = c.optString("version"),
                        desc = c.optString("description"),
                        tags = tags,
                    )
                }
                activity?.runOnUiThread {
                    _b?.progress?.visibility = View.GONE
                    if (items.isEmpty()) {
                        _b?.empty?.visibility = View.VISIBLE
                    } else {
                        adapter?.setAll(items)
                    }
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    _b?.progress?.visibility = View.GONE
                    _b?.empty?.visibility = View.VISIBLE
                    _b?.empty?.text = "⚠️ Server unreachable: ${e.message}"
                }
            }
        }
    }

    override fun onDestroyView() {
        adapter = null
        _b = null
        super.onDestroyView()
    }
}
