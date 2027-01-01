@file:OptIn(ExperimentalMultiplatform::class)

package clipper2.core

/**
 * `@JsExport` for classes: it is `kotlin.js.JsExport` on Kotlin/JS and absent everywhere else.
 *
 * Kotlin/Wasm allows `@JsExport` on top-level functions only, so common code can't use it on classes.
 */
@OptionalExpectation
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
internal expect annotation class JsClassExport()
