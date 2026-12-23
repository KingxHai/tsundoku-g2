package eu.kanade.tachiyomi.data.localapi

/**
 * The local API's entries on the app graph, kept apart from `AppGraph` so upstream's file only gains
 * one supertype. Android-created classes (the service, the boot receiver) are member-injected; Compose
 * screens and the novel viewers reach the rest through `context.appGraph`.
 */
interface LocalApiGraph {
    val localApiPreferences: LocalApiPreferences
    val localApiController: LocalApiController

    fun inject(localApiService: LocalApiService)
    fun inject(localApiBootReceiver: LocalApiBootReceiver)
}
