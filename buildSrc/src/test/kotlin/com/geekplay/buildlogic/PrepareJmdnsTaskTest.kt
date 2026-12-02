package com.geekplay.buildlogic

import org.junit.Assert.*
import org.junit.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.TypeInsnNode

class PrepareJmdnsTaskTest {
    @Test
    fun replacesOnlyTheMulticastConstructorWithThePreBindReuseFactory() {
        val node = ClassNode()
        ClassReader(patchJmdnsSocket(fixture())).accept(node, 0)
        val instructions = node.methods.single().instructions.toArray()
        assertFalse(instructions.any { it is TypeInsnNode && it.opcode == Opcodes.NEW })
        val factory = instructions.filterIsInstance<MethodInsnNode>().single()
        assertEquals(Opcodes.INVOKESTATIC, factory.opcode)
        assertEquals("com/geekplay/platform/android/network/SharedMdnsSocket", factory.owner)
        assertEquals("open", factory.name)
        assertEquals("(Ljava/net/SocketAddress;)Ljava/net/MulticastSocket;", factory.desc)
        assertEquals(Opcodes.ARETURN, instructions.last().opcode)
    }

    @Test
    fun changedUpstreamConstructionFailsInsteadOfSilentlyProducingAnUnpatchedJar() {
        assertThrows(NoSuchElementException::class.java) {
            patchJmdnsSocket(fixture("java/net/DatagramSocket"))
        }
    }

    private fun fixture(socketClass: String = "java/net/MulticastSocket"): ByteArray {
        val writer = ClassWriter(0)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "javax/jmdns/impl/JmDNSImpl", null, "java/lang/Object", null)
        writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "openMulticastSocket",
            "(Ljava/net/SocketAddress;)Ljava/net/MulticastSocket;", null, null).apply {
            visitCode()
            visitTypeInsn(Opcodes.NEW, socketClass)
            visitInsn(Opcodes.DUP)
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, socketClass, "<init>", "(Ljava/net/SocketAddress;)V", false)
            visitInsn(Opcodes.ARETURN)
            visitMaxs(3, 1)
            visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }
}
