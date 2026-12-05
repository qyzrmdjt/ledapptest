package com.risha.led

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.net.*
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.*

class Wheel(c: Context, private val onPick: (Float, Float, Boolean) -> Unit) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.WHITE
    }
    private val hues = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
    var hue = 0f
    var sat = 1f

    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f - 20f
        val cx = width / 2f
        val cy = height / 2f
        p.shader = SweepGradient(cx, cy, hues, null)
        c.drawCircle(cx, cy, r, p)
        p.shader = RadialGradient(cx, cy, r, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)
        p.shader = null
        val a = Math.toRadians(hue.toDouble())
        c.drawCircle(cx + (cos(a) * sat * r).toFloat(), cy + (sin(a) * sat * r).toFloat(), 16f, mark)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        val r = min(width, height) / 2f - 20f
        val dx = e.x - width / 2f
        val dy = e.y - height / 2f
        var ang = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
        if (ang < 0) ang += 360f
        hue = ang
        sat = min(hypot(dx, dy) / r, 1f)
        invalidate()
        onPick(hue, sat, e.action == MotionEvent.ACTION_UP)
        return true
    }
}

class MainActivity : Activity() {
    private var bright = 1f
    private var lastSend = 0L
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var ip: EditText
    private lateinit var status: TextView
    private lateinit var wheel: Wheel

    private fun pkt(vararg v: Int): ByteArray {
        val sum = v.sum() and 0xFF
        return (v.toList() + sum).map { it.toByte() }.toByteArray()
    }

    private fun send(data: ByteArray) {
        val addr = ip.text.toString().trim()
        if (addr.isEmpty()) { status.text = "введи ip или нажми найти"; return }
        io.execute {
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(addr, 5577), 1500)
                    s.getOutputStream().apply { write(data); flush() }
                }
                runOnUiThread { status.text = "ок" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "ошибка: ${e.message}" }
            }
        }
    }

    private fun sendColor(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSend < 80) return
        lastSend = now
        val col = Color.HSVToColor(floatArrayOf(wheel.hue, wheel.sat, bright))
        send(pkt(0x31, Color.red(col), Color.green(col), Color.blue(col), 0, 0xF0, 0x0F))
    }

    private fun discover() {
        status.text = "ищу..."
        thread {
            try {
                DatagramSocket().use { s ->
                    s.broadcast = true
                    s.soTimeout = 2500
                    val m = "HF-A11ASSISTHREAD".toByteArray()
                    s.send(DatagramPacket(m, m.size, InetAddress.getByName("255.255.255.255"), 48899))
                    val buf = ByteArray(256)
                    val rp = DatagramPacket(buf, buf.size)
                    s.receive(rp)
                    val found = String(buf, 0, rp.length).split(",")[0]
                    runOnUiThread {
                        ip.setText(found)
                        getSharedPreferences("p", MODE_PRIVATE).edit().putString("ip", found).apply()
                        status.text = "нашла $found"
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "не нашла, введи ip руками" }
            }
        }
    }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setOnClickListener { f() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        v.forEach { addView(it) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val prefs = getSharedPreferences("p", MODE_PRIVATE)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF121212.toInt())
            setPadding(pad, pad * 2, pad, pad)
        }

        ip = EditText(this).apply {
            hint = "ip контроллера"
            setText(prefs.getString("ip", ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setSingleLine()
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    prefs.edit().putString("ip", s.toString().trim()).apply()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        root.addView(row(ip, Button(this).apply {
            text = "найти"; isAllCaps = false
            setOnClickListener { discover() }
        }))

        status = TextView(this).apply { setTextColor(Color.GRAY); text = "" }
        root.addView(status)

        wheel = Wheel(this) { _, _, up -> sendColor(up) }
        wheel.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        root.addView(wheel)

        root.addView(TextView(this).apply { text = "яркость"; setTextColor(Color.WHITE) })
        root.addView(SeekBar(this).apply {
            max = 100
            progress = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    bright = max(p, 1) / 100f
                    if (u) sendColor(false)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { sendColor(true) }
            })
        })

        root.addView(row(
            btn("вкл") { send(pkt(0x71, 0x23, 0x0F)) },
            btn("выкл") { send(pkt(0x71, 0x24, 0x0F)) }
        ))
        root.addView(row(
            btn("плавно") { send(pkt(0x61, 0x25, 0x10, 0x0F)) },
            btn("прыжки") { send(pkt(0x61, 0x37, 0x10, 0x0F)) },
            btn("строб") { send(pkt(0x61, 0x30, 0x10, 0x0F)) }
        ))

        setContentView(root)
    }
}
