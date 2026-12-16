package club.xiaojiawei.hs.compatibility

import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes.*
import java.nio.file.Path
import java.util.jar.JarFile

/**
 * 检查插件字节码对目标 SDK 的静态接口兼容性
 * @author 肖嘉威
 * @date 2026/11/5 21:23
 */
object SdkCompatibilityChecker {
    /**
     * pluginJars 包含插件及随包依赖；sdkJars 包含目标 SDK 及其公开 API 模块。
     * sdkPackages 使用点分包名，包含子包，用于识别已被删除的 SDK 类型。
     * hostDependencies 提供宿主共享依赖，仅用于解析类型层次，不扫描其方法体。
     * 检查使用当前 JVM 的多版本 JAR 视图及平台类，不加载或执行被检查的类。
     */
    fun check(
        pluginJars: List<Path>,
        sdkJars: List<Path>,
        sdkPackages: Set<String>,
        hostDependencies: List<Path> = emptyList(),
    ): CompatibilityReport {
        val problems = linkedSetOf<CompatibilityProblem>()
        if (pluginJars.isEmpty() || sdkJars.isEmpty() || sdkPackages.isEmpty() || sdkPackages.any {
            it.split('.').any { part -> part.isEmpty() || !Character.isJavaIdentifierStart(part[0]) ||
                part.any { character -> !Character.isJavaIdentifierPart(character) } }
        }) {
            return CompatibilityReport(listOf(CompatibilityProblem(ProblemKindEnum.INPUT_ERROR, null, "", "",
                "必须提供插件 JAR、目标 SDK JAR 和有效的 SDK 包名", true)))
        }
        val sdk = readJars(sdkJars, false, problems)
        val dependencies = readJars(hostDependencies, false, problems)
        val plugins = readJars(pluginJars, true, problems)
        val prefixes = sdkPackages.map { it.replace('.', '/') + "/" }
        val index = linkedMapOf<String, ClassModel>()
        index.putAll(plugins.filterKeys { it !in sdk && prefixes.none(it::startsWith) })
        index.putAll(dependencies)
        index.putAll(sdk)
        val analysis = Analysis(index, sdk.keys, prefixes, problems)
        plugins.values.filter { index[it.name] === it && !analysis.isSdk(it.name) }.forEach(analysis::check)
        return CompatibilityReport(problems.toList())
    }

    private fun readJars(paths: List<Path>, plugin: Boolean, problems: MutableSet<CompatibilityProblem>): Map<String, ClassModel> {
        val classes = linkedMapOf<String, ClassModel>()
        for (path in paths.map { it.toAbsolutePath().normalize() }.distinct()) {
            try {
                JarFile(path.toFile(), false, JarFile.OPEN_READ, Runtime.version()).use { jar ->
                    jar.versionedStream().use { entries ->
                        entries.filter { !it.isDirectory && it.name.endsWith(".class") &&
                            !it.name.startsWith("META-INF/") && it.name != "module-info.class" }.forEach { entry ->
                            try {
                                val model = ClassModel(path, plugin)
                                jar.getInputStream(entry).use { input ->
                                    ClassReader(input).accept(model, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES or
                                        if (plugin) 0 else ClassReader.SKIP_CODE)
                                }
                                if (classes.putIfAbsent(model.name, model) != null) {
                                    problems += CompatibilityProblem(ProblemKindEnum.DUPLICATE_CLASS, path, entry.name, model.name,
                                        "同一类路径中存在重复类型", true)
                                }
                            } catch (error: Exception) {
                                problems += CompatibilityProblem(ProblemKindEnum.INPUT_ERROR, path, entry.name, "",
                                    error.message ?: error.javaClass.name, true)
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                problems += CompatibilityProblem(ProblemKindEnum.INPUT_ERROR, path, "", "", error.message ?: error.javaClass.name, true)
            }
        }
        return classes
    }
}

/**
 * 当前目标类路径中的符号解析和 SDK 契约检查。
 */
private class Analysis(
    private val classes: MutableMap<String, ClassModel>,
    private val sdkClasses: Set<String>,
    private val sdkPackages: List<String>,
    private val problems: MutableSet<CompatibilityProblem>,
) {
    private val absent = mutableSetOf<String>()

    fun isSdk(name: String) = name in sdkClasses || sdkPackages.any(name::startsWith)

    private fun issue(owner: ClassModel, source: String, target: String, kind: ProblemKindEnum, message: String, incomplete: Boolean = false) {
        problems += CompatibilityProblem(kind, owner.archive, "${owner.name}.$source", target, message, incomplete)
    }

    private fun find(name: String, from: ClassModel, source: String): ClassModel? {
        classes[name]?.let { return it }
        if (name !in absent && !isSdk(name)) {
            try {
                ClassLoader.getPlatformClassLoader().getResourceAsStream("$name.class")?.use { input ->
                    val model = ClassModel(null, false)
                    ClassReader(input).accept(model, ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
                    classes[name] = model
                    return model
                }
            } catch (error: Exception) {
                issue(from, source, name, ProblemKindEnum.INPUT_ERROR, "无法读取平台类：${error.message}", true)
            }
            absent += name
        }
        issue(from, source, name, if (isSdk(name)) ProblemKindEnum.MISSING_CLASS else ProblemKindEnum.MISSING_DEPENDENCY,
            if (isSdk(name)) "目标 SDK 中不存在该类型" else "缺少分析所需的依赖类型", !isSdk(name))
        return null
    }

    private fun hierarchy(root: ClassModel, from: ClassModel, source: String): List<ClassModel> {
        val result = linkedMapOf<String, ClassModel>()
        val visiting = mutableSetOf<String>()
        fun visit(node: ClassModel) {
            if (node.name in visiting) {
                issue(from, source, node.name, ProblemKindEnum.INVALID_HIERARCHY, "类型继承关系存在环", true)
                return
            }
            if (result.putIfAbsent(node.name, node) != null) return
            visiting += node.name
            (listOfNotNull(node.parent) + node.interfaces).forEach { find(it, from, source)?.let(::visit) }
            visiting -= node.name
        }
        visit(root)
        return result.values.toList()
    }

    private fun subtype(child: ClassModel, parent: ClassModel): Boolean =
        hierarchy(child, child, "<hierarchy>").any { it.name == parent.name }

    private fun samePackage(first: ClassModel, second: ClassModel) = first.plugin == second.plugin &&
        first.name.substringBeforeLast('/', "") == second.name.substringBeforeLast('/', "")

    private fun accessible(member: Member, from: ClassModel): Boolean = when {
        member.access and ACC_PUBLIC != 0 -> true
        member.isPrivate -> {
            val host = member.owner.nestHost ?: member.owner.name
            val otherHost = from.nestHost ?: from.name
            member.owner === from || host == otherHost && samePackage(member.owner, from) &&
                classes[host]?.let { nest ->
                    (member.owner.name == host || member.owner.name in nest.nestMembers) &&
                        (from.name == host || from.name in nest.nestMembers)
                } == true
        }
        samePackage(member.owner, from) -> true
        member.access and ACC_PROTECTED != 0 -> subtype(from, member.owner)
        else -> false
    }

    private fun field(owner: ClassModel, key: MemberKey, from: ClassModel, source: String, visited: MutableSet<String> = mutableSetOf()): Member? {
        if (!visited.add(owner.name)) return null
        owner.fields[key]?.let { return it }
        owner.interfaces.forEach { name ->
            find(name, from, source)?.let { field(it, key, from, source, visited) }?.let { return it }
        }
        return owner.parent?.let { find(it, from, source) }?.let { field(it, key, from, source, visited) }
    }

    private fun interfaceMethods(owners: List<ClassModel>, key: MemberKey, from: ClassModel, source: String): List<Member> {
        val candidates = owners.flatMap { hierarchy(it, from, source) }.distinctBy { it.name }
            .filter { it.isInterface }.mapNotNull { it.methods[key] }.filter { !it.isStatic && !it.isPrivate }
        return candidates.filter { candidate -> candidates.none {
            it.owner !== candidate.owner && subtype(it.owner, candidate.owner)
        } }
    }

    private fun method(owner: ClassModel, key: MemberKey, from: ClassModel, source: String): List<Member> {
        owner.methods[key]?.let { return listOf(it) }
        if (key.name == "<init>") return emptyList()
        if (owner.isInterface) {
            val objectMethod = find("java/lang/Object", from, source)?.methods?.get(key)
            if (objectMethod != null && objectMethod.access and ACC_PUBLIC != 0 && !objectMethod.isStatic) return listOf(objectMethod)
        } else {
            var parent = owner.parent
            val visited = mutableSetOf(owner.name)
            while (parent != null && visited.add(parent)) {
                val type = find(parent, from, source) ?: break
                type.methods[key]?.let { return listOf(it) }
                parent = type.parent
            }
        }
        val candidates = interfaceMethods(listOf(owner), key, from, source)
        val defaults = candidates.filter { !it.isAbstract }
        return if (defaults.isNotEmpty()) defaults else candidates.take(1)
    }

    fun check(type: ClassModel) {
        val ancestors = hierarchy(type, type, "<hierarchy>")
        type.parent?.let { name ->
            val parent = find(name, type, "<super>")
            if (parent != null && isSdk(name)) {
                if (parent.isInterface) issue(type, "<super>", name, ProblemKindEnum.TYPE_MISMATCH, "父类已变为接口")
                if (parent.access and ACC_FINAL != 0) issue(type, "<super>", name, ProblemKindEnum.FINAL_TYPE, "不能继承 final 类型")
            }
        }
        for (name in listOfNotNull(type.parent) + type.interfaces) {
            val parent = find(name, type, "<hierarchy>") ?: continue
            if (!isSdk(name)) continue
            if (parent.access and ACC_PUBLIC == 0 && !samePackage(type, parent)) {
                issue(type, "<hierarchy>", name, ProblemKindEnum.INACCESSIBLE, "父类型不可访问")
            }
            if (name in type.interfaces && !parent.isInterface) issue(type, "<interfaces>", name, ProblemKindEnum.TYPE_MISMATCH, "接口已变为类")
            if (parent.permitted.isNotEmpty() && type.name !in parent.permitted) {
                issue(type, "<hierarchy>", name, ProblemKindEnum.FINAL_TYPE, "未被 sealed 类型允许继承")
            }
        }
        for (use in type.types) {
            val target = find(use.name, type, use.source) ?: continue
            if (!isSdk(target.name)) continue
            if (target.access and ACC_PUBLIC == 0 && !samePackage(type, target)) {
                issue(type, use.source, use.name, ProblemKindEnum.INACCESSIBLE, "SDK 类型不可访问")
            }
            if (use.instantiate && (target.isInterface || target.access and ACC_ABSTRACT != 0)) {
                issue(type, use.source, use.name, ProblemKindEnum.TYPE_MISMATCH, "不能实例化接口或抽象类")
            }
        }
        for (use in type.references) checkReference(type, use)

        val sdkAncestors = ancestors.drop(1).filter { isSdk(it.name) }
        val contractAncestors = if (sdkAncestors.isEmpty()) emptyList() else ancestors.drop(1)
        for (declared in type.methods.values.filter { it.key.name != "<init>" && it.key.name != "<clinit>" }) {
            for (ancestor in contractAncestors) {
                val inherited = ancestor.methods[declared.key] ?: continue
                if (inherited.isPrivate || !accessible(inherited, type)) continue
                if (!ancestor.isInterface && declared.isStatic != inherited.isStatic) {
                    issue(type, declared.key.toString(), "${ancestor.name}.${declared.key}", ProblemKindEnum.STATIC_MISMATCH, "继承成员的 static 属性不匹配")
                }
                if (!inherited.isStatic && inherited.access and ACC_FINAL != 0) {
                    issue(type, declared.key.toString(), "${ancestor.name}.${declared.key}", ProblemKindEnum.FINAL_METHOD, "覆盖了 SDK 的 final 方法")
                }
            }
        }
        if (!type.isInterface && type.access and ACC_ABSTRACT == 0) {
            val keys = contractAncestors.flatMap { it.methods.values }.filter { !it.isStatic && !it.isPrivate && !it.key.name.startsWith('<') }
                .map { it.key }.distinct()
            for (key in keys) {
                val selected = method(type, key, type, key.toString())
                val requiresPublic = contractAncestors.any { it.isInterface && it.methods[key]?.let { m -> !m.isStatic && !m.isPrivate } == true }
                if (selected.size > 1) issue(type, key.toString(), key.toString(), ProblemKindEnum.DEFAULT_METHOD_CONFLICT, "继承了冲突的默认方法")
                else if (selected.isEmpty() || selected[0].let { it.isAbstract || it.isStatic || it.isPrivate ||
                        requiresPublic && it.access and ACC_PUBLIC == 0 }) {
                    issue(type, key.toString(), key.toString(), ProblemKindEnum.ABSTRACT_METHOD, "具体插件类未实现 SDK 要求的方法")
                }
            }
        }
        for (lambda in type.lambdas) {
            val interfaces = lambda.interfaces.mapNotNull { find(it, type, lambda.source) }
            interfaces.filter { isSdk(it.name) && !it.isInterface }.forEach {
                issue(type, lambda.source, it.name, ProblemKindEnum.TYPE_MISMATCH, "Lambda 目标接口已变为类")
            }
            if (interfaces.none { hierarchy(it, type, lambda.source).any { ancestor -> isSdk(ancestor.name) } }) continue
            val keys = interfaces.flatMap { hierarchy(it, type, lambda.source) }.filter { it.isInterface }
                .flatMap { it.methods.values }.filter { !it.isStatic && !it.isPrivate }.map { it.key }.distinct()
            for (key in keys) {
                if (key in lambda.implemented) continue
                val objectMethod = find("java/lang/Object", type, lambda.source)?.methods?.get(key)
                if (objectMethod != null && objectMethod.access and ACC_PUBLIC != 0 && !objectMethod.isStatic) continue
                val selected = interfaceMethods(interfaces, key, type, lambda.source).filter { !it.isAbstract }
                if (selected.size > 1) issue(type, lambda.source, key.toString(), ProblemKindEnum.DEFAULT_METHOD_CONFLICT, "Lambda 接口存在默认方法冲突")
                else if (selected.isEmpty()) issue(type, lambda.source, key.toString(), ProblemKindEnum.ABSTRACT_METHOD, "Lambda 未实现 SDK 接口的抽象方法")
            }
        }
    }

    private fun checkReference(type: ClassModel, use: MemberUse) {
        if (use.owner.startsWith("[")) return
        val owner = find(use.owner, type, use.source) ?: return
        if (hierarchy(owner, type, use.source).none { isSdk(it.name) }) return
        val symbol = "${use.owner}.${use.key}"
        if (!use.field && use.interfaceOwner != owner.isInterface) {
            issue(type, use.source, symbol, ProblemKindEnum.TYPE_MISMATCH, "方法引用的类/接口类型不匹配")
            return
        }
        val members = if (use.field) listOfNotNull(field(owner, use.key, type, use.source)) else method(owner, use.key, type, use.source)
        if (members.isEmpty()) {
            issue(type, use.source, symbol, if (use.field) ProblemKindEnum.MISSING_FIELD else ProblemKindEnum.MISSING_METHOD, "目标 SDK 中无法解析该成员")
            return
        }
        if (members.size > 1) {
            issue(type, use.source, symbol, ProblemKindEnum.DEFAULT_METHOD_CONFLICT, "存在多个最具体的默认方法")
            return
        }
        val member = members.single()
        if (!accessible(member, type)) issue(type, use.source, symbol, ProblemKindEnum.INACCESSIBLE, "SDK 成员不可访问")
        if (member.isStatic != use.isStatic) issue(type, use.source, symbol, ProblemKindEnum.STATIC_MISMATCH, "成员的 static 属性与调用方式不匹配")
        if (!use.field && use.opcode == INVOKESPECIAL && member.isAbstract) {
            issue(type, use.source, symbol, ProblemKindEnum.ABSTRACT_METHOD, "直接调用的方法已变为抽象方法")
        }
        if (use.field && use.opcode in setOf(PUTFIELD, PUTSTATIC) && member.access and ACC_FINAL != 0 &&
            (member.owner !== type || !(use.opcode == PUTFIELD && use.source.startsWith("<init>(") ||
                use.opcode == PUTSTATIC && use.source.startsWith("<clinit>(")))) {
            issue(type, use.source, symbol, ProblemKindEnum.FINAL_FIELD, "不能写入 SDK 的 final 字段")
        }
    }
}
