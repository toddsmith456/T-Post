package social.tbone.ui.compose

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guarantees one navigation action per composer instance. SEND success and the
 * × button share this gate, so even a duplicated one-shot effect or a late
 * signer callback cannot pop the graph twice.
 */
internal class ComposeExitGate {
    private val handled = AtomicBoolean(false)

    fun runOnce(action: () -> Unit) {
        if (handled.compareAndSet(false, true)) action()
    }

    /**
     * T-Post's writer lives on as the WRITE tab, so it has to be able to run
     * again after a publish or a discarded draft instead of locking itself out
     * after the first one.
     */
    fun reset() {
        handled.set(false)
    }
}
