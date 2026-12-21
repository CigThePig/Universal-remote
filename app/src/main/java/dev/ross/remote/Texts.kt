package dev.ross.remote

import androidx.annotation.StringRes

// Resolves user-facing text produced outside Compose, such as controller notices.
// The application installs the Android resolver. JVM tests keep the fallback, which
// names the resource and its arguments instead of translating them.
object Texts {
    @Volatile
    var resolve: (Int, Array<out Any>) -> String = { id, args ->
        "@string/$id" + if (args.isEmpty()) "" else args.joinToString(prefix = " (", postfix = ")")
    }

    fun get(@StringRes id: Int, vararg args: Any): String = resolve(id, args)
}
