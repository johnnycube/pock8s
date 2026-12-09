package io.github.johnnycube.pock8s.domain.guard

/**
 * Marks what builds a write authority of its own: a second [WriteWindow], [ActionGuard], [OpenWriteWindow], `WriteGate`
 * or `PreviewWrite` beside the app's one, or a ticket straight from a guard. Only tests need that.
 *
 * The app has one write authority, built by its graph. Every ticket carries the guard that minted it, and every port
 * that sends one claims it with the guard the graph gave it ([WriteTicket.claim]), so a ticket of a second authority
 * sends nothing there. That is the guarantee; this marker and the private constructors are defence in depth.
 *
 * The marker is internal: no source outside `domain` can name it, so `@OptIn` of it does not compile there. Only a
 * compiler flag opts in: `domain-testing`'s build file sets it, for its test fixture `TestWriteAuthority`.
 * `WriteGateArchitectureTest` keeps the flag out of every other build file and refuses a suppression of the opt-in
 * error, which the compiler would accept.
 */
@RequiresOptIn(
    level = RequiresOptIn.Level.ERROR,
    message = "Builds a second write authority. Tests only: main code gets the app's one authority from its graph.",
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR, AnnotationTarget.CLASS)
internal annotation class SecondWriteAuthority
