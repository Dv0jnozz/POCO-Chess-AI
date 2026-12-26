package com.poco.chessai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.FloatBuffer

@RunWith(AndroidJUnit4::class)
class OnnxModelSmokeTest {
    @Test
    fun modelExecutesOnAndroidCpu() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val model = context.assets.open("models/chessq-lite-v4-int8.onnx").use { it.readBytes() }
        val env = OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            env.createSession(model, options).use { session ->
                val inputName = session.inputNames.single()
                val shape = longArrayOf(1, 3, 644, 644)
                val data = FloatArray(3 * 644 * 644)
                OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { output ->
                        assertEquals(1, output.size())
                        val result = output[0].value as Array<Array<FloatArray>>
                        assertEquals(1, result.size)
                        assertEquals(64, result[0].size)
                        assertEquals(13, result[0][0].size)
                    }
                }
            }
        }
    }
}
