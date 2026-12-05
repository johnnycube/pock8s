package io.github.johnnycube.pock8s.domain.di

/**
 * Scope of everything that belongs to one cluster session: the API client, watch caches, the permission cache and,
 * later, streaming sessions. `ClusterGraph` in the app shell is a Metro graph extension with this scope; one exists
 * per live session and is closed on eviction, lock or removal.
 *
 * App-wide singletons use Metro's own `dev.zacsweers.metro.AppScope` with `@SingleIn(AppScope::class)`. Use cases are
 * unscoped `@Inject` classes: they hold no state, so a new instance per injection is correct and cheap.
 *
 * The marker lives in the domain (decision 0001) so domain services and adapters can name the scope without
 * depending on the shell.
 */
abstract class ClusterScope private constructor()
