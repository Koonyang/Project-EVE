package eve.core.power

/** 저장된다. 이름을 바꾸지 말 것. */
enum class NapPhase {
    AWAKE,
    /** 물어봤다. 거절해도 충전하기 전까지 여기 머물러 다시 묻지 않는다. */
    ASKED,
    /** 승인했고 절전이 켜지기를 기다린다. */
    WAITING,
    ASLEEP,
}

data class PowerNow(val percent: Int, val charging: Boolean, val saving: Boolean)

enum class NapMove { NONE, ASK, /** 물어본 것을 거둔다. */ WITHDRAW, SLEEP, WAKE }

/** 배터리가 얼마 없을 때 절전을 묻고, 절전인 동안 빌레도 재운다. */
object Nap {
    const val ASK_AT = 15

    fun next(phase: NapPhase, p: PowerNow, enabled: Boolean = true): Pair<NapPhase, NapMove> = when {
        p.charging || !enabled -> NapPhase.AWAKE to when (phase) {
            NapPhase.AWAKE -> NapMove.NONE
            NapPhase.ASLEEP -> NapMove.WAKE
            else -> NapMove.WITHDRAW
        }
        phase == NapPhase.ASLEEP && !p.saving -> NapPhase.ASKED to NapMove.WAKE
        phase == NapPhase.WAITING && p.saving -> NapPhase.ASLEEP to NapMove.SLEEP
        phase == NapPhase.AWAKE && !p.saving && p.percent <= ASK_AT -> NapPhase.ASKED to NapMove.ASK
        else -> phase to NapMove.NONE
    }
}
