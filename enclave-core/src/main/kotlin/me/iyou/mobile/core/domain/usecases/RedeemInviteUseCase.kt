package me.iyou.mobile.core.domain.usecases

import me.iyou.mobile.core.crypto.DidRustBridge
import me.iyou.mobile.core.domain.models.AirlockInvite
import me.iyou.mobile.core.domain.models.EnclaveError

interface RedeemInviteUseCase {
    suspend fun execute(token: String): AirlockInvite
}

class DefaultRedeemInviteUseCase(
    private val cryptoBridge: DidRustBridge
) : RedeemInviteUseCase {

    override suspend fun execute(token: String): AirlockInvite {
        val invite = cryptoBridge.inspectAirlockInvite(token)
        if (!invite.isValid()) {
            throw EnclaveError.AirlockBlocked("Invite token has expired")
        }
        return invite
    }
}
