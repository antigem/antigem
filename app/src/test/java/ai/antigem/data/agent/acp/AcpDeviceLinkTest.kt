package ai.antigem.data.agent.acp

import ai.antigem.data.agent.ChatSessionStore
import ai.antigem.data.devicelink.*
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AcpDeviceLinkTest{
    @get:Rule val temp=TemporaryFolder()
    private fun endpoint()=DatagramSocket(0,InetAddress.getByName("127.0.0.1")).use{"127.0.0.1:"+it.localPort}
    private fun key():IdentityVault {
        val pair=KeyPairGenerator.getInstance("EC").apply{initialize(ECGenParameterSpec("secp256r1"))}.generateKeyPair()
        return IdentityVault{pair}
    }
    @Test fun twoObserversAndOneLinkOnlyClient(){
        val worker=System.getenv("ANTIGEM_ACP_TEST_PEER")
        val bridge=System.getenv("ANTIGEM_ACP_TEST_BRIDGE")
        org.junit.Assume.assumeTrue(!worker.isNullOrBlank()&&!bridge.isNullOrBlank())
        val bin=File(requireNotNull(bridge)).copyTo(temp.newFolder().resolve("agy_ide_bridge"))
        check(bin.setExecutable(true,true))
        val state=temp.newFolder().resolve("link")
        withAcpBridge(temp.newFolder()){server->
            withAcpBridge(temp.newFolder()){observer->
                val host=AcpChatBackend(this,ChatSessionStore(),temp.newFolder(),{server})
                val first=AcpDeviceLink(temp.newFolder(),{observer},{null})
                val second=AcpDeviceLink(temp.newFolder(),{error("A local agent owner was requested")},{null})
                host.link.vault=key();first.vault=key();second.vault=key()
                try{
                    openWork(host,workDraft(requireNotNull(worker),temp.newFolder(),1,"operator"))
                    host.link.use("Origin",endpoint(),false){origin->
                        val direct=AcpLinkOnly{binding,ip,port,name,vault,ready->
                            LinkOwner.bind(binding,{true},{LinkLaunch(bin,state,port,ip).start(binding)}){
                                withPairing(name,vault){ready(this,origin.version)}
                            }
                        }
                        first.use("Viewer",endpoint(),false){one->
                            second.use("Viewer",endpoint(),false,direct){two->
                                val pair=origin.pairing
                                suspend fun join(client:AcpLinkConnection):AcpLinkedChat{
                                    val offered=pair.invite()
                                    val mirror=client.pairing
                                    val response=mirror.confirm(mirror.review(offered.text))
                                    mirror.complete(pair.confirm(pair.review(response.text)).text)
                                    val channel=mirror.connect(mirror.peers().single(),origin.address)
                                    withTimeout(3000){while(channel.owner.local !in pair.connections.value){pair.refreshConnections();delay(20)}}
                                    return client.linked(channel,2)
                                }
                                val a=join(one)
                                val refused=runCatching{join(two)}.exceptionOrNull()
                                assertEquals("identity_changed",(refused as? PairFailure)?.reason)
                                assertEquals(a.channel.owner.local,pair.peers().single().id)
                                two.pairing.cancel()
                                pair.edit(pair.peers().single(),PeerEdit.RENAME,"First viewer")
                                val b=join(two)
                                assertNotEquals(a.channel.owner.local,b.channel.owner.local)
                                assertFalse(two.canHost)
                                assertTrue(runCatching{two.share(2,true,true,false,"","")}.isFailure)
                                origin.share(2,true,true,false,"","")
                                val permissions=pair.permissions
                                permissions.whileVisible{
                                    suspend fun review(remote:AcpLinkedChat,op:String):HostReview{
                                        val pin=pair.peers().single{it.id==remote.channel.owner.local}
                                        val offer=permissions.snapshot().services.single{it.operation==op}
                                        permissions.reviewService(pin,pair.connections.value.getValue(pin.id),offer)
                                        return requireNotNull(permissions.snapshot().review)
                                    }
                                    permissions.decide(review(a,"chat.read"),AccessChoice.SESSION)
                                    permissions.decide(review(b,"chat.read"),AccessChoice.SESSION)
                                    a.refresh();b.refresh()
                                    permissions.decide(review(a,"chat.write"),AccessChoice.ONCE)
                                    // Swap labels. Grants stay pinned to the installations.
                                    pair.edit(pair.peers().single{it.id==b.channel.owner.local},PeerEdit.RENAME,"Temporary")
                                    pair.edit(pair.peers().single{it.id==a.channel.owner.local},PeerEdit.RENAME,"Viewer")
                                    pair.edit(pair.peers().single{it.id==b.channel.owner.local},PeerEdit.RENAME,"First viewer")
                                    assertTrue(runCatching{permissions.decide(review(b,"chat.write"),AccessChoice.ONCE)}.isFailure)
                                    assertTrue(runCatching{b.offer(LinkedAcpOp.SEND)}.isFailure)
                                    val req=a.offer(LinkedAcpOp.SEND)
                                    req.perform(text="shared prompt")
                                    withTimeout(5000){host.outcome.first{it=="end_turn"}}
                                    a.refresh();b.refresh()
                                    assertEquals(a.rows.value,b.rows.value)
                                    assertTrue(b.rows.value.any{it.text=="shared prompt"})
                                    val old=b.offer(LinkedAcpOp.READ)
                                    pair.disconnect(pair.connections.value.getValue(b.channel.owner.local))
                                    assertTrue(runCatching{old.perform()}.isFailure)
                                    a.refresh()
                                }
                            }
                        }
                    }
                }finally{host.close()}
                assertFalse(state.walk().any{it.name=="receipts.db"||it.name=="assignments.db"})
            }
        }
    }

    @Test fun twoPrivateOwnersOneShotWriterAndHandoff(){
        val peer=System.getenv("ANTIGEM_ACP_TEST_PEER")
        org.junit.Assume.assumeTrue(!peer.isNullOrEmpty())
        val hostState=temp.newFolder()
        val clientState=temp.newFolder()
        withAcpBridge(temp.newFolder()){server->
            withAcpBridge(temp.newFolder()){client->
                val owner=AcpChatBackend(this,ChatSessionStore(),hostState,{server})
                val viewer=AcpChatBackend(this,ChatSessionStore(),clientState,{client})
                owner.link.vault=key()
                viewer.link.vault=key()
                try {
                    openWork(owner,workDraft(requireNotNull(peer),temp.newFolder(),2,"primary"))
                    owner.link.use("Host",endpoint(),false){host->
                        viewer.link.use("Reader",endpoint(),false){remote->
                            val a=host.pairing
                            val b=remote.pairing
                            val invitation=a.invite()
                            val response=b.confirm(b.review(invitation.text))
                            val receipt=a.confirm(a.review(response.text))
                            b.complete(receipt.text)
                            val pinA=b.peers().single()
                            val pinB=a.peers().single()
                            val connection=b.connect(pinA,host.address)
                            withTimeout(3000){while(pinB.id !in a.connections.value){a.refreshConnections();delay(20)}}
                            val inbound=a.connections.value.getValue(pinB.id)
                            val mirror=remote.linked(connection,1)
                            val broker=a.permissions
                            assertTrue(host.canHost)
                            assertFalse(remote.canHost)
                            host.share(1,true,true,false,"","reviewed transfer")
                            broker.whileVisible{
                                suspend fun grant(method:String,choice:AccessChoice){
                                    val entry=broker.snapshot().services.single{it.operation==method}
                                    broker.reviewService(pinB,inbound,entry)
                                    val approval=requireNotNull(broker.snapshot().review)
                                    if(method=="chat.write")assertEquals(listOf(AccessChoice.DENY,AccessChoice.ONCE),approval.choices)
                                    broker.decide(approval,choice)
                                }
                                assertTrue(runCatching{mirror.refresh()}.isFailure)
                                grant("chat.read",AccessChoice.SESSION)
                                mirror.refresh()
                                assertTrue(mirror.rows.value.isEmpty())
                                assertTrue(runCatching{mirror.offer(LinkedAcpOp.SEND)}.isFailure)
                                grant("chat.write",AccessChoice.ONCE)
                                withTimeout(3000){owner.linkedWriter.first{it}}
                                assertFalse(owner.submit("competing send"))
                                val write=mirror.offer(LinkedAcpOp.SEND)
                                assertEquals("true",write.perform(text="remote message").field("accepted"))
                                assertTrue(runCatching{write.perform(text="duplicate")}.isFailure)
                                assertTrue(runCatching{mirror.offer(LinkedAcpOp.SEND)}.isFailure)
                                withTimeout(5000){owner.outcome.first{it=="end_turn"};owner.linkedWriter.first{!it}}
                                assertTrue(owner.messages.value.first().id.startsWith("acp-link/"))
                                assertEquals("remote message",owner.messages.value.first().content)
                                mirror.refresh()
                                val visible=mirror.rows.value.joinToString(" "){it.text}
                                assertTrue(visible.contains("remote message"))
                                assertTrue(visible.contains("Public result"))
                                assertFalse(visible.contains("private-only"))
                                assertFalse(visible.contains("hidden-value"))
                                val count=mirror.rows.value.size
                                mirror.refresh()
                                assertEquals(count,mirror.rows.value.size)
                                grant("chat.handoff",AccessChoice.ONCE)
                                val handoff=mirror.offer(LinkedAcpOp.HANDOFF)
                                assertEquals("reviewed transfer",handoff.perform().text("excerpt"))
                                assertNull(viewer.currentConversation.value)
                                host.withdraw()
                                assertTrue(runCatching{mirror.refresh()}.isFailure)
                                host.share(1,true,false,false,"","")
                                grant("chat.read",AccessChoice.SESSION)
                                assertTrue(runCatching{mirror.refresh()}.exceptionOrNull() is PairFailure)
                                val fresh=remote.linked(connection,1)
                                fresh.refresh()
                                assertTrue(fresh.rows.value.isEmpty())
                                a.edit(pinB,PeerEdit.REVOKE)
                                assertTrue(runCatching{fresh.refresh()}.isFailure)
                            }
                        }
                    }
                    assertNull(owner.link.active.value)
                    assertNull(viewer.link.active.value)
                    assertFalse(clientState.walk().filter{it.isFile}.any{it.readText().contains("remote message")})
                }finally{owner.close();viewer.close()}
            }
        }
    }
}
