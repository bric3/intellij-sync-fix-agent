package io.github.bric3.idea.syncfix;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

final class LibraryNameLookup {
    private static final String TARGET =
            "org.jetbrains.kotlin.idea.gradleJava.configuration.KotlinGradleLibraryDataService";
    private static final ClassDesc OWNER = ClassDesc.of(TARGET);
    private static final ClassDesc PROVIDER = ClassDesc.of(
            "com.intellij.openapi.externalSystem.service.project.IdeModifiableModelsProvider");
    private static final ClassDesc LIBRARY = ClassDesc.of("com.intellij.openapi.roots.libraries.Library");
    private static final ClassDesc DATA = ClassDesc.of("com.intellij.openapi.externalSystem.model.project.LibraryData");
    private static final ClassDesc APIs = ClassDesc.of("com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil");
    private static final ClassDesc MAP = ClassDesc.of("java.util.Map");
    private static final ClassDesc HASH_MAP = ClassDesc.of("java.util.HashMap");
    private static final String INDEX = "buildLibraryNameIndex";
    private static final MethodTypeDesc BUILD_INDEX = MethodTypeDesc.of(MAP, PROVIDER);
    private static final MethodTypeDesc POST_PROCESS = MethodTypeDesc.of(
            ConstantDescs.CD_void, ClassDesc.of("java.util.Collection"),
            ClassDesc.of("com.intellij.openapi.externalSystem.model.project.ProjectData"),
            ClassDesc.of("com.intellij.openapi.project.Project"), PROVIDER);
    private static final MethodTypeDesc OLD_LOOKUP = MethodTypeDesc.of(LIBRARY, DATA);

    static void verifyLookupContract(byte[] provider, byte[] api) {
        // The map assumes the same enumeration order and name comparison as findIdeLibrary.
        BytecodeSignature.require(provider, "fe31193d8ebbf545118063cc887710d6162d87b61a0df022a6d7cebe9760a042",
                "findIdeLibrary" + OLD_LOOKUP.descriptorString(),
                "getAllLibraries" + MethodTypeDesc.of(LIBRARY.arrayType()).descriptorString());
        BytecodeSignature.require(api, "0bdc2b2f90232a9079de240902e67f50898b9401f9c974c11c553910cabc24fc",
                "isRelated" + MethodTypeDesc.of(ConstantDescs.CD_boolean, LIBRARY, DATA).descriptorString());
    }

    static byte[] rewrite(byte[] bytes) {
        BytecodeSignature.require(bytes, "962ae50fde67d09e07319857a61f838178a17a9f149ad1ee3a0a97143f513bbd",
                "postProcess" + POST_PROCESS.descriptorString());
        var classFile = ClassFile.of();
        var model = classFile.parse(bytes);
        if (model.methods().stream().anyMatch(method ->
                method.methodName().equalsString(INDEX) && method.methodTypeSymbol().equals(BUILD_INDEX))) {
            throw new IllegalArgumentException("Existing " + INDEX + " in " + TARGET);
        }
        int[] replacements = {0};
        var object = ConstantDescs.CD_Object;
        var string = ConstantDescs.CD_String;
        var indexLookup = MethodTypeDesc.of(object, object);

        var replaceLoopLookup = ClassTransform.transformingMethodBodies(
                method -> method.methodName().equalsString("postProcess") && method.methodTypeSymbol().equals(POST_PROCESS),
                CodeTransform.ofStateful(() -> new CodeTransform() {
                    private int index;
                    private int libraryData;

                    @Override
                    public void atStart(java.lang.classfile.CodeBuilder code) {
                        index = code.allocateLocal(TypeKind.REFERENCE);
                        libraryData = code.allocateLocal(TypeKind.REFERENCE);
                        code.aconst_null().astore(index);
                    }

                    @Override
                    public void accept(java.lang.classfile.CodeBuilder code, java.lang.classfile.CodeElement element) {
                        if (!(element instanceof InvokeInstruction call)
                                || call.opcode() != Opcode.INVOKEINTERFACE
                                || !call.owner().asSymbol().equals(PROVIDER)
                                || !call.name().equalsString("findIdeLibrary")
                                || !call.typeSymbol().equals(OLD_LOOKUP)) {
                            code.with(element);
                            return;
                        }
                        replacements[0]++;
                        var ready = code.newLabel();
                        code.astore(libraryData);
                        code.aload(index).ifnonnull(ready);
                        code.dup().invokestatic(OWNER, INDEX, BUILD_INDEX).astore(index);
                        code.labelBinding(ready);
                        code.pop().aload(index).aload(libraryData);
                        code.invokevirtual(DATA, "getInternalName", MethodTypeDesc.of(string));
                        code.invokeinterface(MAP, "get", indexLookup).checkcast(LIBRARY);
                    }
                }));

        var addIndexBuilder = ClassTransform.endHandler(builder ->
                builder.withMethodBody(INDEX, BUILD_INDEX, ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC, code -> {
                    var loop = code.newLabel();
                    var done = code.newLabel();
                    code.new_(HASH_MAP).dup().invokespecial(HASH_MAP, "<init>", ConstantDescs.MTD_void).astore(1);
                    code.aload(0).invokeinterface(PROVIDER, "getAllLibraries", MethodTypeDesc.of(LIBRARY.arrayType())).astore(2);
                    code.iconst_0().istore(3);
                    code.labelBinding(loop);
                    code.iload(3).aload(2).arraylength().if_icmpge(done);
                    code.aload(2).iload(3).aaload().astore(4);
                    code.aload(1).aload(4).invokestatic(APIs, "getLibraryName", MethodTypeDesc.of(string, LIBRARY));
                    code.aload(4).invokeinterface(MAP, "putIfAbsent", MethodTypeDesc.of(object, object, object)).pop();
                    code.iinc(3, 1).goto_(loop);
                    code.labelBinding(done).aload(1).areturn();
                }));
        byte[] rewritten = classFile.transformClass(model, replaceLoopLookup.andThen(addIndexBuilder));
        if (replacements[0] != 1) throw new IllegalStateException("Expected exactly one library lookup");
        return rewritten;
    }

}
