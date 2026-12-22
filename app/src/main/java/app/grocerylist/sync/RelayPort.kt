package app.grocerylist.sync

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.RelayClient

/** What a sync round needs from the network. The test fakes it; the app uses [NetRelays]. URLs are in connection order. */
interface RelayPort {
    suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult>
    suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult>
}

class NetRelays(private val client: RelayClient = RelayClient()) : RelayPort {
    override suspend fun publish(urls: List<String>, event: NostrEvent) = client.publishAll(urls, event)
    override suspend fun query(urls: List<String>, filter: Filter) = client.queryAll(urls, filter)
}
