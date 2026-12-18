package ai.personalai.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import ai.personalai.app.MainActivity
import ai.personalai.app.databinding.FragmentMemoryBinding
import ai.personalai.app.net.Api
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * Memory — persistent facts the assistant keeps between sessions.
 * All values are real, read from / memory written by the server.
 */
class MemoryFragment : Fragment() {

    companion object {
        fun newInstance() = MemoryFragment()
    }

    private var _b: FragmentMemoryBinding? = null
    private val b get() = _b!!
    private var adapter: MemoryAdapter? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _b = FragmentMemoryBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val a = MemoryAdapter(onDelete = { item -> deleteItem(item) })
        adapter = a
        b.list.layoutManager = LinearLayoutManager(requireContext())
        b.list.adapter = a

        b.btnAdd.setOnClickListener {
            val key = b.key.text.toString().trim()
            val value = b.value.text.toString().trim()
            if (key.isEmpty() || value.isEmpty()) {
                toast("Both key and value are required")
                return@setOnClickListener
            }
            thread {
                try {
                    runBlocking {
                        Api.post(
                            "/memory",
                            JSONObject().put("key", key).put("value", value),
                        )
                    }
                    activity?.runOnUiThread {
                        b.key.setText("")
                        b.value.setText("")
                        load()
                    }
                } catch (e: Exception) {
                    activity?.runOnUiThread { toast("Save failed: ${e.message}") }
                }
            }
        }

        load()
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        thread {
            try {
                val o = runBlocking { Api.getObj("/memory") }
                val obj = o.optJSONObject("memory") ?: JSONObject()
                val keys = obj.keys().asSequence().toList().sorted()
                val items = keys.map { k ->
                    MemoryItem(k, obj.optString(k))
                }
                activity?.runOnUiThread {
                    adapter?.setAll(items)
                    _b?.empty?.visibility =
                        if (items.isEmpty()) View.VISIBLE else View.GONE
                }
            } catch (e: Exception) {
                activity?.runOnUiThread {
                    _b?.empty?.visibility = View.VISIBLE
                    _b?.empty?.text = "⚠️ ${e.message}"
                }
            }
        }
    }

    private fun deleteItem(item: MemoryItem) {
        thread {
            try {
                runBlocking {
                    Api.delete("/memory", JSONObject().put("key", item.text))
                }
                activity?.runOnUiThread { load() }
            } catch (e: Exception) {
                activity?.runOnUiThread { toast("Delete failed: ${e.message}") }
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroyView() {
        adapter = null
        _b = null
        super.onDestroyView()
    }
}
