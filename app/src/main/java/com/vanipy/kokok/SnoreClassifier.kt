package com.vanipy.kokok

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One 0.975 s window in, one snoring score out. Runs fully on the phone. */
interface SnoreClassifier {
    fun score(window: FloatArray): Float
    fun close()
}

/** YAMNet (bundled asset, class 38 "Snoring"). General sound model, not trained on the user's voice. */
class YamnetSnoreClassifier private constructor(private val interpreter: Interpreter) : SnoreClassifier {
    private val input = ByteBuffer.allocateDirect(NightNoiseModel.WINDOW * 4).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(521) }

    override fun score(window: FloatArray): Float {
        input.rewind()
        input.asFloatBuffer().put(window, 0, NightNoiseModel.WINDOW)
        interpreter.run(input, output)
        return output[0][NightNoiseModel.SNORE_CLASS]
    }

    override fun close() {
        closeModel(input) { interpreter.close() }
    }

    companion object {
        /** Null when the model or runtime cannot load; the caller then keeps levels only. */
        /**
         * The model's bytes. Named so a test can refuse them: the arm where the model cannot be
         * loaded is what keeps the night session on levels only, and it cannot be reached while the
         * asset is always there.
         */
        internal var readModel: (Context) -> ByteArray =
            { c -> c.assets.open("yamnet.tflite").use { it.readBytes() } }

        /**
         * Lets the model go, then zeroes the buffer whatever the close did: a native close refuses
         * while the interpreter is in use, and the night's last window must not stay in memory
         * either way. Named so a test drives the refusal - a healthy phone never makes its own
         * close throw, and a JVM cannot load the model to try.
         */
        internal fun closeModel(input: ByteBuffer, close: () -> Unit) {
            try { close() } catch (e: Exception) {}
            input.rewind()
            for (i in 0 until NightNoiseModel.WINDOW) input.putFloat(0f)
        }

        fun open(c: Context): SnoreClassifier? = try {
            val bytes = readModel(c)
            val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            buf.put(bytes); buf.rewind()
            val it = Interpreter(buf, Interpreter.Options().setNumThreads(2))
            YamnetSnoreClassifier(it)
        } catch (e: Throwable) { null }
    }
}
