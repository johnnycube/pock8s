package io.github.johnnycube.pock8s.data.kube.writes

import java.io.File
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.classfile.Instruction
import java.lang.classfile.MethodModel
import java.lang.classfile.Opcode
import java.lang.classfile.instruction.FieldInstruction
import java.lang.classfile.instruction.InvokeDynamicInstruction
import java.lang.classfile.instruction.InvokeInstruction
import java.lang.classfile.instruction.LoadInstruction
import java.lang.classfile.instruction.NewObjectInstruction
import java.lang.classfile.instruction.StoreInstruction
import java.lang.classfile.instruction.TypeCheckInstruction
import java.lang.reflect.AccessFlag
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The write channel's bytecode (M4-5 design 8.2), over every class of the module's main output, read with the JDK's
 * class-file API: resolved code, so an alias, a reference or a scope function hides no call. The compiler keeps every
 * other module from naming a writer (`checkCompileClasspaths`, `checkWriteFence`); this keeps the module itself to one
 * writer, built with a [TicketCheck]. The rules and their names are the same in poctos (`data-talos-writes`):
 *
 * - exactly one call of kube-kmp's `writer`, in [writerFor], and none of `writer$default` (which picks `SendCheck.Always`
 *   inside the library);
 * - its check is a `TicketCheck` built right there: constructed, kept in a local that nothing else writes, and handed to
 *   the call (a cast to `SendCheck` allowed);
 * - `TicketCheck` is final, its one constructor takes the ticket and the expected write, no other class implements
 *   `SendCheck` and none extends it;
 * - no class implements `KubeWriter` or `KubeWriterProvider`;
 * - no `invokedynamic` makes a `SendCheck` (a lambda or a reference converted to one), and nothing reads `SendCheck.Always`;
 * - no public declaration of the module names a type of the writes artifact: its committed ABI dump (`api/`, which
 *   `check` keeps current) is read against the classes of the artifact's own jar, not a package, since the writes
 *   artifact also holds types in the client's package (design 6.2).
 */
class WriterBytecodeTest {
    private val output: File = File(TicketCheck::class.java.protectionDomain.codeSource.location.toURI())
    private val classes: List<ClassModel> = output.walkTopDown()
        .filter { it.isFile && it.extension == "class" }
        .map { ClassFile.of().parse(it.toPath()) }
        .toList()

    private fun ClassModel.name(): String = thisClass().asInternalName()

    private fun MethodModel.instructions(): List<Instruction> =
        code().map { code -> code.elementList().filterIsInstance<Instruction>() }.orElse(emptyList())

    private fun calls(): List<Triple<ClassModel, MethodModel, Int>> = classes.flatMap { model ->
        model.methods().flatMap { method ->
            method.instructions().withIndex()
                .filter { (_, it) ->
                    it is InvokeInstruction && it.owner().asInternalName().startsWith(KUBE_KMP) &&
                        it.name().stringValue().startsWith("writer")
                }
                .map { (index, _) -> Triple(model, method, index) }
        }
    }

    @Test
    fun theModuleIsRead() {
        assertTrue(classes.size > 20, "read ${classes.size} classes in $output")
        assertTrue(classes.any { it.name() == TICKET_CHECK }, "$output holds the channel")
    }

    @Test
    fun exactlyOneCallBuildsAWriterInWriterFor() {
        val calls = calls()
        assertEquals(1, calls.size, calls.joinToString { (c, m, _) -> "${c.name()}.${m.methodName().stringValue()}" })
        val (owner, method, index) = calls.single()
        val call = method.instructions()[index] as InvokeInstruction
        assertEquals("writer", call.name().stringValue(), "not writer\$default, which sends with SendCheck.Always")
        assertEquals("writerFor", method.methodName().stringValue(), owner.name())
        assertEquals("$PACKAGE/TicketCheckKt", owner.name())
    }

    @Test
    fun theCheckIsATicketCheckBuiltRightBefore() {
        val (_, method, index) = calls().single()
        val code = method.instructions()
        val argument = code.subList(0, index).reversed()
            .dropWhile { it is TypeCheckInstruction && it.opcode() == Opcode.CHECKCAST && it.type().asInternalName() == SEND_CHECK }
            .first()
        assertTrue(argument is LoadInstruction, "the check is handed over from a local: $argument")
        val stores = code.withIndex().filter { (_, it) -> it is StoreInstruction && it.slot() == argument.slot() }
        assertEquals(1, stores.size, "nothing else writes the local: $stores")
        val built = code[stores.single().index - 1]
        assertTrue(
            built is InvokeInstruction && built.opcode() == Opcode.INVOKESPECIAL &&
                built.owner().asInternalName() == TICKET_CHECK && built.name().stringValue() == "<init>",
            "the local holds a TicketCheck constructed right before: $built",
        )
        assertTrue(stores.single().index < index)
        val made = code.filterIsInstance<NewObjectInstruction>().map { it.className().asInternalName() }
        assertEquals(listOf(TICKET_CHECK, "$PACKAGE/Armed"), made)
    }

    @Test
    fun theTicketCheckIsTheOnlyCheckAndFinal() {
        val implementing = classes.flatMap { model -> model.interfaces().map { model.name() to it.asInternalName() } }
        assertEquals(listOf(TICKET_CHECK to SEND_CHECK), implementing.filter { (_, it) -> it == SEND_CHECK })
        assertEquals(
            emptyList(),
            classes.filter {
                it.superclass().map { s -> s.asInternalName() == TICKET_CHECK }.orElse(false)
            }.map { it.name() },
        )
        val check = classes.single { it.name() == TICKET_CHECK }
        assertTrue(AccessFlag.FINAL in check.flags().flags(), "final")
        val constructors = check.methods().filter { it.methodName().stringValue() == "<init>" }.map { it.methodType().stringValue() }
        assertEquals(listOf("(L$DOMAIN/guard/WriteTicket;L$PACKAGE/ExpectedWrite;)V"), constructors)
        // `internal` is Kotlin's, not the class file's: the source says it.
        val source = File("src/commonMain/kotlin/io/github/johnnycube/pock8s/data/kube/writes/TicketCheck.kt").readText()
        assertTrue(Regex("""(?m)^internal class TicketCheck\(""").containsMatchIn(source))
    }

    @Test
    fun noClassIsAWriterOrAWriterProvider() {
        val implementing = classes.flatMap { model -> model.interfaces().map { model.name() to it.asInternalName() } }
        assertEquals(emptyList(), implementing.filter { (_, it) -> it == WRITER || it == WRITER_PROVIDER })
    }

    @Test
    fun noLambdaIsACheckAndNothingNamesTheCheckThatAllowsEverything() {
        val found = classes.flatMap { model ->
            model.methods().flatMap { method ->
                method.instructions().mapNotNull { instruction ->
                    val where = "${model.name()}.${method.methodName().stringValue()}"
                    when {
                        instruction is InvokeDynamicInstruction &&
                            instruction.typeSymbol().returnType().descriptorString() == "L$SEND_CHECK;" ->
                            "$where: a lambda made a SendCheck"
                        instruction is FieldInstruction &&
                            instruction.owner().asInternalName() in setOf(SEND_CHECK, "$SEND_CHECK\$Companion") ->
                            "$where: reads ${instruction.name().stringValue()}"
                        instruction is InvokeInstruction && instruction.owner().asInternalName() == "$SEND_CHECK\$Companion" ->
                            "$where: calls ${instruction.name().stringValue()}"
                        else -> null
                    }
                }
            }
        }
        assertEquals(emptyList(), found)
    }

    @Test
    fun noPublicDeclarationNamesATypeOfTheWritesArtifact() {
        val dump = File("api").walkTopDown().filter { it.isFile && it.extension == "api" }.toList()
        assertTrue(dump.isNotEmpty(), "the module's ABI dump is committed under api/")
        val text = dump.joinToString("\n") { it.readText() }
        assertTrue("io/github/johnnycube/pock8s/data/kube/writes/KubeWriteChannels" in text, "the dump holds the channel")
        val artifact = writesArtifactClasses()
        assertTrue(setOf(WRITER, SEND_CHECK, OUTGOING_WRITE).all { it in artifact }, "read ${artifact.size} classes")
        // Every internal name in the text, bare (a class line) or as a descriptor's `L…;`, generic arguments included.
        fun namesOf(source: String) = INTERNAL_NAME.findAll(source).map { it.value }
            .mapNotNull { token -> token.takeIf { it in artifact } ?: token.removePrefix("L").takeIf { it in artifact } }
            .distinct().toList()
        assertEquals(listOf(OUTGOING_WRITE), namesOf("()Ljava/util/List<L$OUTGOING_WRITE;>;"), "the scan reads a generic descriptor")
        assertEquals(emptyList(), namesOf(text), "public declarations of the channel name these types of the writes artifact")
        // The JVM dump has erased descriptors only: a List<OutgoingWrite> shows as a List. The generic signatures of every
        // class and member it lists say the rest.
        val generic = publicDeclarations(text).flatMap { (owner, members) ->
            val model = classes.single { it.name() == owner }
            val own =
                listOfNotNull(model.findAttribute(Attributes.signature()).map { "$owner: ${it.signature().stringValue()}" }.orElse(null))
            own + model.methods().filter { "${it.methodName().stringValue()} ${it.methodType().stringValue()}" in members }
                .mapNotNull { m ->
                    m.findAttribute(Attributes.signature()).map {
                        "$owner.${m.methodName().stringValue()}: ${it.signature().stringValue()}"
                    }.orElse(null)
                } +
                model.fields().filter { "field ${it.fieldName().stringValue()} ${it.fieldType().stringValue()}" in members }
                    .mapNotNull { f ->
                        f.findAttribute(Attributes.signature()).map {
                            "$owner.${f.fieldName().stringValue()}: ${it.signature().stringValue()}"
                        }.orElse(null)
                    }
        }
        assertEquals(
            emptyList(),
            generic.filter {
                namesOf(it).isNotEmpty()
            },
            "generic signatures of public declarations name the writes artifact",
        )
    }

    /** The classes of the dump, each with its members as `name descriptor` and its fields as `field name descriptor`. */
    private fun publicDeclarations(dump: String): Map<String, Set<String>> {
        val declarations = mutableMapOf<String, MutableSet<String>>()
        var owner: String? = null
        dump.lines().map { it.trim() }.forEach { line ->
            val opened = Regex("""\bclass ([\w/$]+)""").find(line)?.takeIf { line.endsWith("{") }
            when {
                opened != null -> owner = opened.groupValues[1].also { declarations[it] = mutableSetOf() }
                line == "}" -> owner = null
                owner != null -> Regex("""\b(field )?([\w<>$-]+) (\S+)$""").find(line)?.let { member ->
                    declarations.getValue(owner!!) += "${member.groupValues[1]}${member.groupValues[2]} ${member.groupValues[3]}"
                }
            }
        }
        return declarations
    }

    /** Every class of kube-kmp's writes artifact, from the jar or class folder that holds its writer on the test's path. */
    private fun writesArtifactClasses(): Set<String> {
        val holder = File(Class.forName(WRITER.replace('/', '.')).protectionDomain.codeSource.location.toURI())
        val entries = if (holder.isDirectory) {
            holder.walkTopDown().filter { it.isFile }.map { it.relativeTo(holder).invariantSeparatorsPath }.toList()
        } else {
            ZipFile(holder).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
        }
        return entries.filter { it.endsWith(".class") && !it.startsWith("META-INF/") }.map { it.removeSuffix(".class") }.toSet()
    }

    private companion object {
        const val KUBE_KMP = "io/github/johnnycube/kubekmp/"
        const val PACKAGE = "io/github/johnnycube/pock8s/data/kube/writes"
        const val DOMAIN = "io/github/johnnycube/pock8s/domain"
        const val TICKET_CHECK = "$PACKAGE/TicketCheck"
        const val SEND_CHECK = "io/github/johnnycube/kubekmp/writes/SendCheck"
        const val WRITER = "io/github/johnnycube/kubekmp/writes/KubeWriter"
        const val OUTGOING_WRITE = "io/github/johnnycube/kubekmp/writes/OutgoingWrite"
        val INTERNAL_NAME = Regex("""[\w$]+(?:/[\w$]+)+""")
        const val WRITER_PROVIDER = "io/github/johnnycube/kubekmp/client/KubeWriterProvider"
    }
}
