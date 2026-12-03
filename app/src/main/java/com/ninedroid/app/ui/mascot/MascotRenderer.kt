package com.ninedroid.app.ui.mascot

import android.content.Context
import android.opengl.Matrix
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.ToneMapper
import com.google.android.filament.ColorGrading
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Merender maskot 3D (assets/mascot/droid.glb) dengan Filament di atas TextureView transparan,
 * lalu menganimasikan bagian-bagiannya: memantul, miring, antena bergoyang, LED berdenyut,
 * berkedip, ganti ekspresi, melompat, air mata, pipi merona.
 */
/**
 * Satu Engine Filament + material bersama untuk semua maskot di layar (splash, chat, panggilan),
 * dengan hitungan pemakai — dibuat saat maskot pertama muncul, dihapus saat maskot terakhir hilang.
 */
private object SharedMascotEngine {
    private var users = 0
    private var engine: Engine? = null
    private var materials: UbershaderProvider? = null
    private var loader: AssetLoader? = null

    fun acquire(): Triple<Engine, UbershaderProvider, AssetLoader> {
        if (engine == null) {
            val e = Engine.create()
            val m = UbershaderProvider(e)
            engine = e; materials = m; loader = AssetLoader(e, m, EntityManager.get())
        }
        users++
        return Triple(engine!!, materials!!, loader!!)
    }

    fun release() {
        users = (users - 1).coerceAtLeast(0)
        if (users > 0) return
        val e = engine ?: return
        loader?.destroy()
        materials?.destroyMaterials(); materials?.destroy()
        e.flushAndWait()
        e.destroy()
        engine = null; materials = null; loader = null
    }
}

class MascotRenderer(context: Context, textureView: TextureView) : Choreographer.FrameCallback {

    companion object {
        /** Filament bisa dimuat di perangkat ini? (sekali cek). */
        val available: Boolean by lazy { runCatching { Filament.init(); Gltfio.init(); true }.getOrDefault(false) }
        private val EYES = listOf("happy", "dot", "focus", "ask", "sad", "angry", "sleep", "wink", "x", "shy")
        private const val EYE_Y = -0.0725f
    }

    private val shared = SharedMascotEngine.acquire()
    private val engine: Engine = shared.first
    private val renderer: Renderer = engine.createRenderer()
    private val scene: Scene = engine.createScene()
    private val view: View = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val lights = IntArray(2) { EntityManager.get().create() }
    private val indirect: IndirectLight
    private val assetLoader = shared.third
    private val colorGrading: ColorGrading = ColorGrading.Builder().toneMapper(ToneMapper.Linear()).build(engine)
    private var frameNo = 0L
    private val resourceLoader = ResourceLoader(engine)
    private val asset: FilamentAsset
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var swapChain: SwapChain? = null
    private val choreographer = Choreographer.getInstance()
    private var running = false
    private var destroyed = false

    private val nodes = HashMap<String, Int>()
    private val base = HashMap<String, FloatArray>()

    // ---- Keadaan animasi
    var mood: MascotMood = MascotMood.HAPPY
        set(value) { if (field != value) { field = value; onMoodChanged() } }
    private var override: MascotMood? = null
    private var overrideUntil = 0L
    /** Arah pandang/kemiringan dari jari atau giroskop, -1..1. */
    var lookX = 0f
    var lookY = 0f
    var reduceMotion = false
    /** Volume suara 0..1 (mic saat mendengar, suara 9droid saat bicara). */
    var levelProvider: () -> Float = { 0f }
    /** 9droid sedang berbicara → visor bergerak seperti mulut. */
    var talking = false
    /** 9droid sedang mendengar → lampu antena mengikuti volume suaramu. */
    var listening = false
    private var talk = 0f

    private var t = 0f
    private var lastNanos = 0L
    private var yaw = 0f; private var pitch = 0f; private var roll = 0f
    private var lift = 0f; private var vLift = 0f
    private var squash = 0f; private var vSquash = 0f
    private var antenna = 0f; private var vAntenna = 0f
    private var eyePop = 1f
    private var nextBlink = 2.5f
    private var blink = 0f
    private var jumpsLeft = 0
    private var shake = 0f
    private var lastShown = ""

    init {
        view.scene = scene
        view.camera = camera
        view.blendMode = View.BlendMode.TRANSLUCENT
        // Tanpa pemetaan nada ACES bawaan (membuat warna pudar/keabu-abuan): warna model tampil apa adanya.
        view.colorGrading = colorGrading
        view.antiAliasing = View.AntiAliasing.FXAA
        view.multiSampleAntiAliasingOptions = view.multiSampleAntiAliasingOptions.apply { enabled = true; sampleCount = 4 }
        renderer.clearOptions = renderer.clearOptions.apply { clear = true; clearColor = floatArrayOf(0f, 0f, 0f, 0f) }
        camera.lookAt(0.0, 0.42, 6.6, 0.0, 0.36, 0.0, 0.0, 1.0, 0.0)

        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 0.97f, 0.94f).intensity(70_000f).direction(0.35f, -0.55f, -1f).castShadows(false)
            .build(engine, lights[0])
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(0.85f, 0.9f, 1f).intensity(25_000f).direction(-0.8f, 0.1f, -0.5f).castShadows(false)
            .build(engine, lights[1])
        lights.forEach { scene.addEntity(it) }
        indirect = IndirectLight.Builder().irradiance(1, floatArrayOf(1f, 1f, 1f)).intensity(20_000f).build(engine)
        scene.indirectLight = indirect

        val bytes = context.assets.open("mascot/droid.glb").use { it.readBytes() }
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        buffer.flip()
        asset = assetLoader.createAsset(buffer) ?: error("Model maskot tidak bisa dimuat")
        resourceLoader.loadResources(asset)
        asset.releaseSourceData()
        scene.addEntities(asset.entities)

        val tm = engine.transformManager
        (listOf("face", "antenna", "led", "visor", "tears", "blush") + EYES.map { "eyes_$it" }).forEach { name ->
            val e = asset.getFirstEntityByName(name)
            if (e != 0) {
                nodes[name] = e
                base[name] = FloatArray(16).also { tm.getTransform(tm.getInstance(e), it) }
            }
        }

        uiHelper.isOpaque = false
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine.destroySwapChain(it) }
                swapChain = engine.createSwapChain(surface, uiHelper.swapChainFlags)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let { engine.destroySwapChain(it); engine.flushAndWait() }
                swapChain = null
            }

            override fun onResized(width: Int, height: Int) {
                view.viewport = Viewport(0, 0, width, height)
                camera.setProjection(26.0, width.toDouble() / max(height, 1), 0.1, 30.0, Camera.Fov.VERTICAL)
            }
        }
        uiHelper.attachTo(textureView)
        onMoodChanged()
    }

    // ---- Interaksi
    /** Ketuk: kedip & malu sebentar, kepala memantul. */
    fun poke() { flash(MascotMood.WINK, 900); vSquash += 3.5f; vAntenna += 4f }
    /** Tekan lama: dielus, malu. */
    fun pet() { flash(MascotMood.SHY, 2200); vLift += 0.6f }
    /** Diketuk berkali-kali / HP digoyang. */
    fun flash(m: MascotMood, ms: Long) {
        override = m; overrideUntil = System.currentTimeMillis() + ms; onMoodChanged()
    }

    private val current: MascotMood
        get() {
            if (override != null && System.currentTimeMillis() > overrideUntil) { override = null; onMoodChanged() }
            return override ?: mood
        }

    private fun onMoodChanged() {
        eyePop = 0.55f
        val m = override ?: mood
        when (m) {
            MascotMood.SUCCESS -> { jumpsLeft = 2; vAntenna += 6f }
            MascotMood.ANGRY -> shake = 1f
            MascotMood.DIZZY -> vAntenna += 8f
            else -> Unit
        }
    }

    // ---- Siklus hidup
    fun start() { if (!running && !destroyed) { running = true; lastNanos = 0; choreographer.postFrameCallback(this) } }
    fun stop() { running = false; choreographer.removeFrameCallback(this) }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running || destroyed) return
        choreographer.postFrameCallback(this)
        // Hemat baterai: saat maskot diam, gambar ±30 fps (±15 fps bila gerak dikurangi).
        frameNo++
        val busy = talking || listening || override != null || jumpsLeft > 0 || shake > 0.01f ||
            abs(vLift) > 0.02f || abs(vSquash) > 0.02f || abs(vAntenna) > 0.02f
        if (!busy && frameNo % (if (reduceMotion) 4 else 2) != 0L) return
        val dt = if (lastNanos == 0L) 1f / 60 else min((frameTimeNanos - lastNanos) / 1e9f, 0.05f)
        lastNanos = frameTimeNanos
        update(if (reduceMotion) 0f else dt)
        val sc = swapChain ?: return
        if (uiHelper.isReadyToRender && renderer.beginFrame(sc, frameTimeNanos)) {
            renderer.render(view)
            renderer.endFrame()
        }
    }

    private fun spring(x: Float, v: Float, target: Float, k: Float, d: Float, dt: Float): Pair<Float, Float> {
        val a = -k * (x - target) - d * v
        val nv = v + a * dt
        return (x + nv * dt) to nv
    }

    private fun approach(x: Float, target: Float, speed: Float, dt: Float) = x + (target - x) * (1 - exp(-speed * dt))

    private fun update(dt: Float) {
        t += dt
        val m = current
        // Target pose per ekspresi.
        var tRoll = 0f; var tPitch = 0f; var bobAmp = 0.035f; var bobHz = 0.38f; var droop = 0f
        when (m) {
            MascotMood.ASKING -> { tRoll = -10f; bobAmp = 0.02f }
            MascotMood.THINKING -> { tRoll = 4f * sin(t * 0.9f); bobAmp = 0.02f }
            MascotMood.WORKING -> { bobHz = 1.6f; bobAmp = 0.012f }
            MascotMood.SAD -> { tPitch = 9f; droop = 0.09f; bobAmp = 0.012f; bobHz = 0.25f }
            MascotMood.SLEEP -> { tPitch = 7f; droop = 0.05f; bobAmp = 0.03f; bobHz = 0.2f }
            MascotMood.DIZZY -> { tRoll = 13f * sin(t * 3.2f); bobAmp = 0.02f }
            MascotMood.SHY -> { tRoll = 7f; tPitch = 4f }
            MascotMood.SUCCESS -> { bobAmp = 0.0f }
            else -> Unit
        }
        if (reduceMotion) { bobAmp = 0f; tRoll = tRoll.coerceIn(-10f, 10f) }
        // Lompatan berhasil.
        if (jumpsLeft > 0 && lift <= 0.001f && vLift <= 0f) { vLift = 2.6f; vSquash -= 2.5f; jumpsLeft-- }
        vLift -= 9.8f * dt * 0.6f
        lift = max(0f, lift + vLift * dt)
        if (lift == 0f && vLift < 0f) { if (vLift < -1f) vSquash += -vLift * 0.8f; vLift = 0f }
        spring(squash, vSquash, 0f, 160f, 9f, dt).let { squash = it.first; vSquash = it.second }
        spring(antenna, vAntenna, 0f, 60f, 3.2f, dt).let { antenna = it.first; vAntenna = it.second }
        if (m == MascotMood.WORKING) vAntenna += sin(t * 40f) * 1.2f * dt * 60f * 0.02f
        // Arah pandang mengikuti jari/giroskop.
        yaw = approach(yaw, lookX * 22f, 8f, dt)
        pitch = approach(pitch, -lookY * 14f + tPitch, 8f, dt)
        roll = approach(roll, tRoll, 6f, dt)
        if (shake > 0f) { shake = max(0f, shake - dt * 1.4f) }
        eyePop = approach(eyePop, 1f, 14f, dt)
        // Kedip.
        nextBlink -= dt
        if (nextBlink <= 0f) { blink = 1f; nextBlink = 2.8f + (t * 7.3f % 2.5f) }
        blink = max(0f, blink - dt * 9f)

        val bob = sin(t * 2f * PI.toFloat() * bobHz) * bobAmp - droop
        val shakeX = if (shake > 0f) sin(t * 55f) * 0.05f * shake else 0f
        val sq = squash * 0.06f
        setTransform("face") { mtx ->
            Matrix.translateM(mtx, 0, shakeX, bob + lift, 0f)
            Matrix.rotateM(mtx, 0, roll, 0f, 0f, 1f)
            Matrix.rotateM(mtx, 0, yaw, 0f, 1f, 0f)
            Matrix.rotateM(mtx, 0, pitch, 1f, 0f, 0f)
            Matrix.scaleM(mtx, 0, 1f + sq, 1f - sq, 1f + sq)
        }
        val lvl = levelProvider().coerceIn(0f, 1f)
        talk = approach(talk, if (talking) lvl else 0f, 22f, dt)
        if (listening && lvl > 0.25f) vAntenna += lvl * 0.4f
        setTransform("antenna") { mtx -> Matrix.rotateM(mtx, 0, antenna * 7f - yaw * 0.25f, 0f, 0f, 1f) }
        // Visor = mulut: mengembang mengikuti suara yang diucapkan.
        setTransform("visor") { mtx -> Matrix.scaleM(mtx, 0, 1f + talk * 0.07f, 1f + talk * 0.38f, 1f + talk * 0.1f) }
        val ledOn = m != MascotMood.SLEEP
        val pulse = when {
            listening -> 0.7f + lvl * 1.3f
            talking -> 0.9f + talk * 0.4f
            m == MascotMood.THINKING || m == MascotMood.LISTENING -> 0.85f + 0.3f * abs(sin(t * 3.4f))
            m == MascotMood.WORKING -> 0.8f + 0.35f * abs(sin(t * 9f))
            else -> 1f
        }
        setTransform("led") { mtx -> val s = if (ledOn) pulse else 0f; Matrix.scaleM(mtx, 0, s, s, s) }

        // Mata: tampilkan satu set sesuai ekspresi.
        val showEyes = m.eyes
        val lookShift = if (m == MascotMood.THINKING) 0.08f * sin(t * 1.3f) else lookX * 0.06f
        val blinkScale = if (m.eyes in setOf("dot", "ask", "happy", "focus")) 1f - blink * 0.9f else 1f
        EYES.forEach { e ->
            setTransform("eyes_$e") { mtx ->
                if (e != showEyes) { Matrix.scaleM(mtx, 0, 0f, 0f, 0f); return@setTransform }
                Matrix.translateM(mtx, 0, lookShift, -lookY * 0.03f, 0f)
                Matrix.translateM(mtx, 0, 0f, EYE_Y, 0f)
                Matrix.scaleM(mtx, 0, eyePop, eyePop * blinkScale, 1f)
                Matrix.translateM(mtx, 0, 0f, -EYE_Y, 0f)
            }
        }
        // Air mata menetes saat sedih.
        setTransform("tears") { mtx ->
            if (m != MascotMood.SAD) { Matrix.scaleM(mtx, 0, 0f, 0f, 0f); return@setTransform }
            val ph = (t * 0.7f) % 1f
            Matrix.translateM(mtx, 0, 0f, -ph * 0.25f, 0f)
            val s = if (ph > 0.8f) (1f - ph) * 5f else min(1f, ph * 6f)
            Matrix.scaleM(mtx, 0, s, s, s)
        }
        setTransform("blush") { mtx ->
            val s = if (m == MascotMood.SHY || m == MascotMood.WINK) 1f else 0f
            Matrix.scaleM(mtx, 0, s, s, s)
        }
        lastShown = showEyes
    }

    private inline fun setTransform(name: String, block: (FloatArray) -> Unit) {
        val e = nodes[name] ?: return
        val b = base[name] ?: return
        val mtx = b.copyOf()
        block(mtx)
        val tm = engine.transformManager
        tm.setTransform(tm.getInstance(e), mtx)
    }

    fun destroy() {
        if (destroyed) return
        stop()
        destroyed = true
        uiHelper.detach()
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = null
        resourceLoader.destroy()
        scene.removeEntities(asset.entities)
        assetLoader.destroyAsset(asset)
        lights.forEach { engine.destroyEntity(it); EntityManager.get().destroy(it) }
        engine.destroyIndirectLight(indirect)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyColorGrading(colorGrading)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        SharedMascotEngine.release()
    }
}
