package com.izzyan.sgdeliveryplanner
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.json.JSONObject
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import java.util.Base64
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class LiveFirestoreTest {
 @Test fun pairCodeContainsOnlyPublicConfigAndSingleUseInvite(){
  val raw=JSONObject().put("project","demo-sg-live-sync").put("apiKey","demo-key").put("invite","a".repeat(32)).toString()
  val pair=parseLivePair("SGLIVE1."+Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray()))
  assertEquals("demo-sg-live-sync",pair.config.project);assertEquals("a".repeat(32),pair.invite)
  assertTrue(runCatching{parseLivePair("bad")}.isFailure)
 }
 @Test fun sendPublishesOnlyAfterChunksAndReusesDigest(){
  MockWebServer().use{ server->
   val body="synthetic delivery result".toByteArray()
   val sha=sellerSHA(body)
   server.enqueue(MockResponse().setResponseCode(404))
   server.enqueue(MockResponse().setBody("{}"))
   server.enqueue(MockResponse().setBody("{}"))
   val root=server.url("/v1").toString().removeSuffix("/")
   val client=LiveFirestore(LiveProject("demo-sg-live-sync","demo"),LiveAuth("runner","refresh","idtoken",Long.MAX_VALUE),{},root,root,root)
   assertEquals(sha,client.send("seller","result","B-DEMO",body))
   val get=server.takeRequest();assertEquals("GET",get.method);assertTrue(get.path!!.endsWith("/toSeller/$sha"))
   assertEquals("Bearer idtoken",get.getHeader("Authorization"))
   val chunk=server.takeRequest();assertEquals("PATCH",chunk.method);assertTrue(chunk.path!!.endsWith("/$sha/chunks/0"));assertEquals(Base64.getEncoder().encodeToString(body),JSONObject(chunk.body.readUtf8()).getJSONObject("fields").getJSONObject("data").getString("bytesValue"))
   val commit=server.takeRequest();assertTrue(commit.path!!.endsWith("/documents:commit"));val w=JSONObject(commit.body.readUtf8()).getJSONArray("writes").getJSONObject(0)
   assertFalse(w.getJSONObject("currentDocument").getBoolean("exists"));assertEquals("REQUEST_TIME",w.getJSONArray("updateTransforms").getJSONObject(0).getString("setToServerValue"))
  }
 }
 @Test fun tamperedRouteChunkIsRejected(){
  MockWebServer().use{server->
   val payload="real".toByteArray();val sha=sellerSHA(payload)
   server.enqueue(MockResponse().setBody(JSONObject().put("fields",liveFields("data" to liveBinary("fake".toByteArray()))).toString()))
   val root=server.url("/v1").toString().removeSuffix("/")
   val c=LiveFirestore(LiveProject("demo-sg-live-sync","demo"),LiveAuth("runner","refresh","idtoken",Long.MAX_VALUE),{},root,root,root)
   assertTrue(runCatching{c.fetch("seller",LivePacket(sha,"route","B-DEMO","2027-01-01T00:00:00Z",4,1))}.isFailure)
  }
 }
}
