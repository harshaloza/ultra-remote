package net.ultraremote.app.protocol.rustdesk

import net.ultraremote.app.proto.LoginResponse
import net.ultraremote.app.proto.PeerInfo

/** What the PC's answer to a login, or to a two-factor code, means. */
sealed interface LoginAnswer {
    class Accepted(val pc: PeerInfo) : LoginAnswer
    /** The password was right and a code is needed as well. @param problem what was wrong with the last one. */
    data class CodeNeeded(val problem: String?) : LoginAnswer
    data class Refused(val reason: String) : LoginAnswer

    companion object {
        /** The texts are RustDesk's own (src/client.rs, and `check_failure` in src/server/connection.rs). */
        fun of(answer: LoginResponse, askedForCode: Boolean): LoginAnswer = when (answer.unionCase) {
            LoginResponse.UnionCase.PEER_INFO -> Accepted(answer.peerInfo)
            LoginResponse.UnionCase.ERROR -> when {
                answer.error == "2FA Required" -> CodeNeeded(null)
                answer.error == "Wrong 2FA Code" -> CodeNeeded("That code isn't right. Try the one shown now.")
                // The PC keeps the connection open for another try.
                askedForCode && answer.error == "Please try 1 minute later" ->
                    CodeNeeded("Too many wrong codes. Wait a minute, then try again.")
                else -> Refused(answer.error)
            }
            else -> Refused("Empty login response")
        }
    }
}
