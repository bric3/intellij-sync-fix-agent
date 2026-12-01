package io.github.bric3.idea.syncfix;

import java.lang.classfile.ClassFile;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.LabelTarget;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Set;

final class BytecodeSignature {
    private static final ClassFile NORMALIZER = ClassFile.of(
            ClassFile.DebugElementsOption.DROP_DEBUG,
            ClassFile.LineNumbersOption.DROP_LINE_NUMBERS,
            ClassFile.StackMapsOption.DROP_STACK_MAPS,
            ClassFile.DeadCodeOption.KEEP_DEAD_CODE);

    private BytecodeSignature() {}

    static void require(byte[] bytes, String expected, String... methods) {
        if (!fingerprint(bytes, methods).equals(expected)) {
            var name = NORMALIZER.parse(bytes).thisClass().asInternalName();
            throw new IllegalArgumentException("Unsupported bytecode for " + name
                    + (methods.length == 0 ? "" : ": " + String.join(", ", methods)));
        }
    }

    static String fingerprint(byte[] bytes, String... methods) {
        var model = NORMALIZER.parse(bytes);
        var requested = Set.of(methods);
        var selected = model.methods().stream()
                .filter(method -> requested.isEmpty() || requested.contains(signature(method)))
                .sorted(Comparator.comparing(BytecodeSignature::signature))
                .toList();
        if (!requested.isEmpty() && selected.size() != requested.size()) {
            throw new IllegalArgumentException("Missing methods in " + model.thisClass().asInternalName()
                    + ": " + String.join(", ", methods));
        }

        // Re-emit the selected code with a fresh constant pool at a fixed class-file version.
        byte[] normalized = NORMALIZER.build(model.thisClass().asSymbol(), builder -> {
            builder.withVersion(ClassFile.JAVA_25_VERSION, 0);
            builder.withFlags(model.flags().flagsMask());
            model.superclass().ifPresent(parent -> builder.withSuperclass(parent.asSymbol()));
            builder.withInterfaceSymbols(model.interfaces().stream().map(ClassEntry::asSymbol).toList());
            if (requested.isEmpty()) {
                model.fields().forEach(field ->
                        builder.withField(field.fieldName(), field.fieldType(), field.flags().flagsMask()));
            }
            for (var method : selected) {
                builder.withMethod(method.methodName(), method.methodType(), method.flags().flagsMask(), target ->
                        method.code().ifPresent(body -> target.withCode(code -> {
                            for (var element : body) {
                                if (element instanceof Instruction || element instanceof LabelTarget
                                        || element instanceof ExceptionCatch) {
                                    code.with(element);
                                }
                            }
                        })));
            }
        });
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(normalized));
        }
        catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    private static String signature(MethodModel method) {
        return method.methodName().stringValue() + method.methodType().stringValue();
    }
}
