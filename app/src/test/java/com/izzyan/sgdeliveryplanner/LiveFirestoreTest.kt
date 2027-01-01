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
 @Test fun deactivateOnlyOurMembershipAndVerifyServerAcknowledgement(){
  MockWebServer().use{server->
   server.enqueue(MockResponse().setBody("{}"))
   server.enqueue(MockResponse().setBody(JSONObject().put("fields",liveFields("active" to liveBoolean(false))).toString()))
   val root=server.url("/v1").toString().removeSuffix("/")
   val c=LiveFirestore(LiveProject("demo-sg-live-sync","demo"),LiveAuth("runner","refresh","idtoken",Long.MAX_VALUE),{},root,root,root)
   c.deactivateMembership("seller")
   val update=server.takeRequest();assertEquals("PATCH",update.method)
   assertTrue(update.path!!.contains("/workspaces/seller/runners/runner?"))
   assertTrue(update.path!!.contains("updateMask.fieldPaths=active"))
   assertTrue(update.path!!.contains("currentDocument.exists=true"))
   val f=JSONObject(update.body.readUtf8()).getJSONObject("fields")
   assertEquals(1,f.length());assertFalse(f.getJSONObject("active").getBoolean("booleanValue"))
   assertTrue(server.takeRequest().path!!.endsWith("/workspaces/seller/runners/runner"))
  }
 }
 @Test fun serverFailureDoesNotCountAsUnpaired(){
  MockWebServer().use{server->
   server.enqueue(MockResponse().setResponseCode(403))
   val root=server.url("/v1").toString().removeSuffix("/")
   val c=LiveFirestore(LiveProject("demo-sg-live-sync","demo"),LiveAuth("runner","refresh","idtoken",Long.MAX_VALUE),{},root,root,root)
   assertEquals(403,(runCatching{c.deactivateMembership("seller")}.exceptionOrNull() as LiveHttpException).code)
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
 @Test fun paymentInboxUsesSeparateMailboxWithIntegrityAndAck(){
  MockWebServer().use{server->
   val raw="synthetic payment packet".toByteArray();val sha=sellerSHA(raw)
   val fields=liveFields("sha" to liveString(sha),"kind" to liveString("payment"),"batch" to liveString("B-DEMO"),"published" to liveTime("2027-01-01T00:00:00Z"),"size" to liveInteger(raw.size),"parts" to liveInteger(1))
   val doc=JSONObject().put("name","projects/demo/databases/(default)/documents/workspaces/seller/runners/runner/toRunnerPayment/"+sha).put("fields",fields)
   server.enqueue(MockResponse().setBody(org.json.JSONArray().put(JSONObject().put("document",doc)).toString()))
   server.enqueue(MockResponse().setBody(JSONObject().put("fields",liveFields("data" to liveBinary(raw))).toString()))
   server.enqueue(MockResponse().setBody("{}"))
   val root=server.url("/v1").toString().removeSuffix("/")
   val c=LiveFirestore(LiveProject("demo-sg-live-sync","demo"),LiveAuth("runner","refresh","idtoken",Long.MAX_VALUE),{},root,root,root)
   val p=c.list("seller","","toRunnerPayment").single()
   assertArrayEquals(raw,c.fetch("seller",p,"toRunnerPayment"))
   c.acknowledgeRoute("seller",p,"toRunnerPayment")
   val query=server.takeRequest();assertTrue(query.body.readUtf8().contains("toRunnerPayment"))
   assertTrue(server.takeRequest().path!!.endsWith("/toRunnerPayment/$sha/chunks/0"))
   assertTrue(server.takeRequest().path!!.contains("/toRunnerPayment/$sha?updateMask.fieldPaths=runnerReceived"))
  }
 }
}
