package eu.kanade.tachiyomi.ui.reader.translation

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * Whether models also run on the phone's accelerator through NNAPI, which only sessions created after a change
 * pick up. Some phones run a model slower or not at all there, so the user turns it on.
 */
@Volatile
internal var useNnapi = false

/** Whether text is cleaned off the art with LaMa rather than MI-GAN, as the settings of the pages being painted say. */
@Volatile
internal var useLama = false

/**
 * A session for the model at [path] that runs on XNNPACK, ONNX Runtime's kernels tuned for phone processors,
 * falling back to its plain ones for a model XNNPACK can't take, and first on NNAPI when [useNnapi].
 */
internal fun OrtEnvironment.createFastSession(path: String): OrtSession {
    if (useNnapi) {
        try {
            return OrtSession.SessionOptions().use { options ->
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                // What NNAPI can't run goes to the kernels below, in this order
                options.addNnapi()
                options.addXnnpack(mapOf("intra_op_num_threads" to threads().toString()))
                createSession(path, options)
            }
        } catch (e: OrtException) {
            logcat(LogPriority.WARN, e) { "NNAPI unavailable for $path" }
        }
    }
    return try {
        OrtSession.SessionOptions().use { options ->
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // XNNPACK runs its own threads, so ONNX Runtime's would only compete with them
            options.setIntraOpNumThreads(1)
            options.addXnnpack(mapOf("intra_op_num_threads" to threads().toString()))
            createSession(path, options)
        }
    } catch (e: OrtException) {
        logcat(LogPriority.WARN, e) { "XNNPACK unavailable for $path" }
        OrtSession.SessionOptions().use { createSession(path, it) }
    }
}

private fun threads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS)

private const val MAX_THREADS = 4
