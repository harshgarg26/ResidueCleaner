package com.dataextract.cleaner

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.format.Formatter
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread

class Source(val label: String, val root: Node?, val note: String?)
class Hit(val node: Node, val source: String, val installed: Boolean, val size: Long)

class MainActivity : Activity() {

    private lateinit var prefix: EditText
    private lateinit var residualOnly: CheckBox
    private lateinit var status: TextView
    private lateinit var list: ListView
    private var hits: List<Hit> = emptyList()
    private val prefs by lazy { getSharedPreferences("saf", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefix = findViewById(R.id.prefix)
        residualOnly = findViewById(R.id.residualOnly)
        status = findViewById(R.id.status)
        list = findViewById(R.id.list)
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE

        findViewById<Button>(R.id.scan).setOnClickListener { scan() }
        findViewById<Button>(R.id.delete).setOnClickListener { deleteSelected() }
        findViewById<Button>(R.id.access).setOnClickListener { requestAccess() }
        findViewById<Button>(R.id.grantData).setOnClickListener { grant("Android/data", 1) }
        findViewById<Button>(R.id.grantObb).setOnClickListener { grant("Android/obb", 2) }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            browse(hits[pos].node)
            true
        }

        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ), 1
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            status.text = "Tap \"Storage access\" and allow All files access, then Scan."
        }
    }

    // ---- Access -------------------------------------------------------------------------

    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        } else if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ), 1
            )
        }
    }

    /** Ask the user to grant a folder via the system picker (works on some Android 11-12 builds). */
    private fun grant(rel: String, code: Int) {
        val initial = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$rel")
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        try {
            startActivityForResult(intent, code)
        } catch (e: Exception) {
            Toast.makeText(this, "No folder picker available", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        val rel = if (requestCode == 2) "Android/obb" else "Android/data"
        val key = if (requestCode == 2) "saf_obb" else "saf_data"
        val picked = try { DocumentsContract.getTreeDocumentId(uri) } catch (e: Exception) { "" }
        if (picked != "primary:$rel") {
            Toast.makeText(this, "Please select the $rel folder itself", Toast.LENGTH_LONG).show()
            return
        }
        contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs.edit().putString(key, uri.toString()).apply()
        status.text = "$rel access saved. Tap Scan."
    }

    // ---- Scanning -----------------------------------------------------------------------

    private fun sources(): List<Source> {
        val base = Environment.getExternalStorageDirectory()
        val out = ArrayList<Source>()
        out.add(Source("Storage", FileNode(base), null))
        out.add(Source("Android/media", FileNode(File(base, "Android/media")), null))
        for ((rel, key) in listOf("Android/data" to "saf_data", "Android/obb" to "saf_obb")) {
            val kids = File(base, rel).listFiles()
            if (kids != null && kids.isNotEmpty()) {
                out.add(Source(rel, FileNode(File(base, rel)), null))
                continue
            }
            val saved = prefs.getString(key, null)
            if (saved != null) {
                val tree = Uri.parse(saved)
                out.add(Source(rel, SafNode(this, tree, DocumentsContract.getTreeDocumentId(tree), rel, true, 0L), null))
            } else {
                out.add(Source(rel, null, "no access (blocked by Android)"))
            }
        }
        return out
    }

    private fun isInstalled(name: String): Boolean = try {
        packageManager.getPackageInfo(name, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun scan() {
        val p = prefix.text.toString().trim()
        if (p.isEmpty()) {
            status.text = "Enter a folder name prefix first."
            return
        }
        status.text = "Scanning..."
        val onlyResidual = residualOnly.isChecked
        thread {
            val found = ArrayList<Hit>()
            val notes = ArrayList<String>()
            for (s in sources()) {
                val root = s.root
                if (root == null) {
                    notes.add("${s.label}: ${s.note}")
                    continue
                }
                val kids = root.children()
                if (kids == null) {
                    notes.add("${s.label}: cannot read")
                    continue
                }
                for (k in kids) {
                    if (!k.name.startsWith(p, ignoreCase = true)) continue
                    val inst = isInstalled(k.name)
                    if (onlyResidual && inst) continue
                    found.add(Hit(k, s.label, inst, k.size()))
                }
            }
            val labels = found.map {
                it.node.name + "\n" + it.source + "  |  " +
                    Formatter.formatShortFileSize(this, it.size) + "  |  " +
                    (if (it.installed) "INSTALLED" else "uninstalled")
            }
            runOnUiThread {
                hits = found
                list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice, labels)
                status.text = "${found.size} match(es)." +
                    (if (notes.isEmpty()) "" else "\nSkipped: " + notes.joinToString("; "))
            }
        }
    }

    // ---- Delete -------------------------------------------------------------------------

    private fun deleteSelected() {
        val sel = (0 until list.count).filter { list.isItemChecked(it) }.map { hits[it] }
        if (sel.isEmpty()) {
            Toast.makeText(this, "Select at least one item", Toast.LENGTH_SHORT).show()
            return
        }
        val installed = sel.count { it.installed }
        val msg = "Permanently delete ${sel.size} item(s)?" +
            if (installed > 0) "\n\n$installed belong to INSTALLED apps; this wipes their data." else ""
        AlertDialog.Builder(this)
            .setTitle("Delete")
            .setMessage(msg)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                thread {
                    val ok = sel.count { it.node.delete() }
                    runOnUiThread {
                        Toast.makeText(this, "Deleted $ok of ${sel.size}", Toast.LENGTH_LONG).show()
                        scan()
                    }
                }
            }
            .show()
    }

    // ---- Browse -------------------------------------------------------------------------

    /** Tap a folder to open it, "Up" to go back, long-press an entry to delete it. */
    private fun browse(node: Node, trail: List<Node> = emptyList()) {
        thread {
            val kids = node.children()
            val labels = kids?.map {
                if (it.isDir) "[folder] " + it.name
                else it.name + "  (" + Formatter.formatShortFileSize(this, it.size()) + ")"
            }
            runOnUiThread {
                if (kids == null || labels == null) {
                    Toast.makeText(this, "Cannot read this folder", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val b = AlertDialog.Builder(this).setTitle(node.name).setNegativeButton("Close", null)
                if (kids.isEmpty()) {
                    b.setMessage("Empty folder")
                } else {
                    b.setItems(labels.toTypedArray()) { _, i ->
                        if (kids[i].isDir) browse(kids[i], trail + node)
                    }
                }
                if (trail.isNotEmpty()) {
                    b.setNeutralButton("Up") { _, _ -> browse(trail.last(), trail.dropLast(1)) }
                }
                val d = b.show()
                d.listView?.setOnItemLongClickListener { _, _, i, _ ->
                    val k = kids[i]
                    AlertDialog.Builder(this)
                        .setTitle("Delete ${k.name}?")
                        .setMessage("This cannot be undone.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            d.dismiss()
                            thread {
                                k.delete()
                                runOnUiThread { browse(node, trail) }
                            }
                        }
                        .show()
                    true
                }
            }
        }
    }
}
