package eve.core

/** 시작 안내의 단계. 적힌 순서대로 보여 준다. [required]가 아닌 것은 쓰고 싶은 기능이 있을 때만. */
enum class SetupStep(val required: Boolean) {
    AI(true), PERMISSIONS(true), ASSISTANT(true),
    ACCESSIBILITY(false), LOCATION_ALWAYS(false), FULL_SCREEN(false), BATTERY(false),
}

object Setup {
    /** 지금 할 일. 꼭 필요한 단계를 다 했으면 null. */
    fun next(done: Set<SetupStep>): SetupStep? = SetupStep.entries.firstOrNull { it.required && it !in done }

    /** 빠진 권한을 사람이 읽는 이름으로. 같은 이름은 하나만. */
    fun missing(needed: Map<String, String>, granted: (String) -> Boolean): List<String> =
        needed.filterKeys { !granted(it) }.values.distinct()
}
