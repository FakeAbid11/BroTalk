package com.fakeabid11.brotalk

/** SDK completion may arrive after a recreated screen changes the desired state. */
internal suspend fun reconcileCameraIntent(
    current: () -> Boolean,
    desired: () -> Boolean,
    apply: suspend (Boolean) -> Unit,
) {
    while(current()) {
        val requested=desired()
        apply(requested)
        if(!current() || desired()==requested) return
    }
}
