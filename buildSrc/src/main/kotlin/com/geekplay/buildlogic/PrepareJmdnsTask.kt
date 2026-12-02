package com.geekplay.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.TypeInsnNode
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Corrects the pinned JmDNS socket bind order without vendoring its entire implementation. */
@CacheableTask
abstract class PrepareJmdnsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceJar: RegularFileProperty

    @get:OutputFile
    abstract val outputJar: RegularFileProperty

    @TaskAction
    fun prepare() {
        val target = outputJar.get().asFile
        target.parentFile.mkdirs()
        var patched = false
        ZipFile(sourceJar.get().asFile).use { source ->
            ZipOutputStream(target.outputStream()).use { output ->
                source.entries().asSequence().forEach { entry ->
                    val bytes = source.getInputStream(entry).use { it.readBytes() }
                    output.putNextEntry(ZipEntry(entry.name).apply { time = 0 })
                    output.write(if (entry.name == "javax/jmdns/impl/JmDNSImpl.class") {
                        patched = true
                        patchJmdnsSocket(bytes)
                    } else bytes)
                    output.closeEntry()
                }
            }
        }
        check(patched) { "Pinned JmDNS jar has no JmDNSImpl class" }
    }
}

internal fun patchJmdnsSocket(bytes: ByteArray): ByteArray {
    val node = ClassNode()
    ClassReader(bytes).accept(node, 0)
    val method = node.methods.single { it.name == "openMulticastSocket" }
    val construction = method.instructions.toArray().filterIsInstance<MethodInsnNode>().single {
        it.owner == "java/net/MulticastSocket" && it.name == "<init>" &&
            it.desc == "(Ljava/net/SocketAddress;)V"
    }
    val allocation = method.instructions.toArray().filterIsInstance<TypeInsnNode>().single {
        it.opcode == Opcodes.NEW && it.desc == "java/net/MulticastSocket"
    }
    check(allocation.next.opcode == Opcodes.DUP) { "Pinned JmDNS socket construction changed" }
    method.instructions.remove(allocation.next)
    method.instructions.remove(allocation)
    method.instructions.set(construction, MethodInsnNode(Opcodes.INVOKESTATIC,
        "com/geekplay/platform/android/network/SharedMdnsSocket", "open",
        "(Ljava/net/SocketAddress;)Ljava/net/MulticastSocket;", false))
    return ClassWriter(ClassWriter.COMPUTE_MAXS).also(node::accept).toByteArray()
}
