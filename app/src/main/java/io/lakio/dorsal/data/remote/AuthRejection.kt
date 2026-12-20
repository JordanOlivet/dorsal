package io.lakio.dorsal.data.remote

// What Dorsal does with an auth the host rejects (docs/PROTOCOL.md section 3.4, the user's word
// D.3). The host seals the code before closing the socket; the rule table is the connection's whole
// decision, so it lives apart from it and is tested without a socket.

internal sealed interface AuthRejection {
    /** The device is gone or was never admitted: no retry reads it anew, and the instance ends FAILED. */
    data class Fatal(val code: String) : AuthRejection

    /** The key was refused: Dorsal clears it, and the pairing token stands for the next attempt. */
    data class Fallback(val code: String) : AuthRejection

    /** A host-side failure a retry may fix: the credential stands and the loop retries it. */
    data class Retry(val code: String) : AuthRejection
}

internal fun classifyAuthRejection(code: String, deviceKeyUsed: Boolean): AuthRejection = when {
    // The device was revoked or never admitted: revoking closes its sockets, and no retry reads it
    // anew (the R-1.7 spike saw the revoke end the device's connections).
    code == "device_revoked" || code == "unauthorized" -> AuthRejection.Fatal(code)
    // The host's registry could not be read: its own failure, which a retry may outlive.
    code == "registry_unavailable" -> AuthRejection.Retry(code)
    // A key the host refuses: Dorsal holds one it cannot use, and the token it kept is the way back.
    deviceKeyUsed -> AuthRejection.Fallback(code)
    // The pairing token itself is refused: the instance is dead, and re-pairing is the answer.
    else -> AuthRejection.Fatal(code)
}
