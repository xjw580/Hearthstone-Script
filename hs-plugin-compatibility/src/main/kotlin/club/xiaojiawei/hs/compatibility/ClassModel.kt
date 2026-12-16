package club.xiaojiawei.hs.compatibility

import org.objectweb.asm.*
import org.objectweb.asm.Opcodes.*
import java.nio.file.Path

/**
 * JVM 类型、成员和静态引用的字节码模型
 * @author 肖嘉威
 * @date 2026/11/5 21:21
 */
internal class ClassModel(val archive: Path?, val plugin: Boolean) : ClassVisitor(ASM9) {
    lateinit var name: String
    var access = 0
    var parent: String? = null
    var interfaces: List<String> = emptyList()
    var nestHost: String? = null
    val nestMembers = mutableSetOf<String>()
    val permitted = mutableSetOf<String>()
    val methods = linkedMapOf<MemberKey, Member>()
    val fields = linkedMapOf<MemberKey, Member>()
    val types = linkedSetOf<TypeUse>()
    val references = linkedSetOf<MemberUse>()
    val lambdas = mutableListOf<LambdaUse>()
    val isInterface get() = access and ACC_INTERFACE != 0

    override fun visit(version: Int, access: Int, name: String, signature: String?, superName: String?, interfaces: Array<out String>?) {
        this.name = name
        this.access = access
        parent = superName
        this.interfaces = interfaces?.toList().orEmpty()
    }

    override fun visitNestHost(nestHost: String) { this.nestHost = nestHost }
    override fun visitNestMember(nestMember: String) { nestMembers += nestMember }
    override fun visitPermittedSubclass(permittedSubclass: String) { permitted += permittedSubclass }

    private fun type(type: Type, source: String) {
        when (type.sort) {
            Type.OBJECT -> types += TypeUse(type.internalName, source)
            Type.ARRAY -> type(type.elementType, source)
            Type.METHOD -> {
                type(type.returnType, source)
                type.argumentTypes.forEach { type(it, source) }
            }
        }
    }

    private fun constant(value: Any?, source: String) {
        when (value) {
            is Type -> type(value, source)
            is Handle -> {
                if (value.tag == H_NEWINVOKESPECIAL) types += TypeUse(value.owner, source, true)
                val opcode = when (value.tag) {
                    H_GETFIELD -> GETFIELD; H_GETSTATIC -> GETSTATIC
                    H_PUTFIELD -> PUTFIELD; H_PUTSTATIC -> PUTSTATIC
                    H_INVOKESTATIC -> INVOKESTATIC; H_INVOKEINTERFACE -> INVOKEINTERFACE
                    H_INVOKESPECIAL, H_NEWINVOKESPECIAL -> INVOKESPECIAL
                    else -> INVOKEVIRTUAL
                }
                member(value.owner, value.name, value.desc, opcode, value.isInterface, source)
            }
            is ConstantDynamic -> {
                type(Type.getType(value.descriptor), source)
                constant(value.bootstrapMethod, source)
                repeat(value.bootstrapMethodArgumentCount) { constant(value.getBootstrapMethodArgument(it), source) }
            }
        }
    }

    private fun member(owner: String, name: String, descriptor: String, opcode: Int, itf: Boolean, source: String) {
        type(Type.getObjectType(owner), source)
        type(Type.getType(descriptor), source)
        references += MemberUse(owner, MemberKey(name, descriptor), opcode, itf, source)
    }

    override fun visitField(access: Int, name: String, descriptor: String, signature: String?, value: Any?): FieldVisitor? {
        fields[MemberKey(name, descriptor)] = Member(this, MemberKey(name, descriptor), access)
        if (plugin) type(Type.getType(descriptor), "$name:$descriptor")
        return null
    }

    override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor? {
        val key = MemberKey(name, descriptor)
        methods[key] = Member(this, key, access)
        if (!plugin) return null
        val source = "$name$descriptor"
        type(Type.getMethodType(descriptor), source)
        return object : MethodVisitor(ASM9) {
            override fun visitTypeInsn(opcode: Int, type: String) {
                if (type.startsWith("[")) type(Type.getType(type), source)
                else types += TypeUse(type, source, opcode == NEW)
            }
            override fun visitMultiANewArrayInsn(descriptor: String, numDimensions: Int) { type(Type.getType(descriptor), source) }
            override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) {
                member(owner, name, descriptor, opcode, false, source)
            }
            override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
                member(owner, name, descriptor, opcode, isInterface, source)
            }
            override fun visitLdcInsn(value: Any) { constant(value, source) }
            override fun visitTryCatchBlock(start: Label, end: Label, handler: Label?, type: String?) {
                type?.let { types += TypeUse(it, source) }
            }
            override fun visitInvokeDynamicInsn(name: String, descriptor: String, bootstrapMethodHandle: Handle, vararg bootstrapMethodArguments: Any) {
                type(Type.getMethodType(descriptor), source)
                constant(bootstrapMethodHandle, source)
                bootstrapMethodArguments.forEach { constant(it, source) }
                if (bootstrapMethodHandle.owner == "java/lang/invoke/LambdaMetafactory") {
                    val result = Type.getReturnType(descriptor)
                    val sam = bootstrapMethodArguments.firstOrNull() as? Type
                    if (result.sort == Type.OBJECT && sam?.sort == Type.METHOD) {
                        val implemented = mutableSetOf(MemberKey(name, sam.descriptor))
                        val markers = mutableListOf<String>()
                        if (bootstrapMethodHandle.name == "altMetafactory") {
                            val flags = bootstrapMethodArguments[3] as Int
                            var cursor = 4
                            if (flags and 2 != 0) {
                                val count = bootstrapMethodArguments[cursor++] as Int
                                repeat(count) { markers += (bootstrapMethodArguments[cursor++] as Type).internalName }
                            }
                            if (flags and 4 != 0) {
                                val count = bootstrapMethodArguments[cursor++] as Int
                                repeat(count) { implemented += MemberKey(name, (bootstrapMethodArguments[cursor++] as Type).descriptor) }
                            }
                        }
                        lambdas += LambdaUse(listOf(result.internalName) + markers, implemented, source)
                    }
                }
            }
        }
    }
}

internal data class MemberKey(val name: String, val descriptor: String) {
    override fun toString() = "$name$descriptor"
}
internal data class Member(val owner: ClassModel, val key: MemberKey, val access: Int) {
    val isStatic get() = access and ACC_STATIC != 0
    val isAbstract get() = access and ACC_ABSTRACT != 0
    val isPrivate get() = access and ACC_PRIVATE != 0
}
internal data class TypeUse(val name: String, val source: String, val instantiate: Boolean = false)
internal data class MemberUse(val owner: String, val key: MemberKey, val opcode: Int, val interfaceOwner: Boolean, val source: String) {
    val field get() = opcode in setOf(GETFIELD, GETSTATIC, PUTFIELD, PUTSTATIC)
    val isStatic get() = opcode == GETSTATIC || opcode == PUTSTATIC || opcode == INVOKESTATIC
}
internal data class LambdaUse(val interfaces: List<String>, val implemented: Set<MemberKey>, val source: String)
