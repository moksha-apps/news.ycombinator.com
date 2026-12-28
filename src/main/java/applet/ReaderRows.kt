package applet

import computer.nirvana.moksha.contracts.Bounds
import computer.nirvana.moksha.contracts.Query
import computer.nirvana.moksha.sdk.Session
import org.json.JSONObject

internal suspend fun Session.readerRows(context: String, name: String, key: String, limit: Int) =
    observe(
        Query(context, name, mapOf("feedKey" to key), policy(name), emptyList(), policy(name)),
        Bounds(0, limit)
    ) { JSONObject(it) }

private fun policy(name: String) = if (name == "front_stories") "public" else "memory"
