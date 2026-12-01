package io.github.bric3.idea.syncfix;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

final class LibraryRootEquality {
    private static final String CLASS = "com.intellij.workspaceModel.core.fileIndex.impl.LibraryRootFileSetData";
    private static final ClassDesc ROOT_DATA = ClassDesc.of(CLASS);
    private static final ClassDesc ID = ClassDesc.of("com.intellij.platform.workspace.jps.entities.LibraryId");
    private static final ClassDesc OBJECTS = ClassDesc.of("java.util.Objects");
    private static final MethodTypeDesc HASH = MethodTypeDesc.of(ConstantDescs.CD_int);

    static byte[] rewrite(byte[] bytes, byte[] sourceRootBytes) {
        // Equality assumes both root types have the same state and constructors as the tested classes.
        BytecodeSignature.require(bytes, "8ff6cd938810761df26f412c44f5ccbd7c22f08cd9aaa7e60a6b7fb2a1a570a4");
        BytecodeSignature.require(sourceRootBytes, "996c148adc0c75cf872b42df487f261b5109f380526dcdce60953212b71c7c65");
        var classFile = ClassFile.of();
        var model = classFile.parse(bytes);

        var object = ConstantDescs.CD_Object;
        var getClass = MethodTypeDesc.of(ConstantDescs.CD_Class);
        var equals = MethodTypeDesc.of(ConstantDescs.CD_boolean, object);
        var objectsEqual = MethodTypeDesc.of(ConstantDescs.CD_boolean, object, object);
        var objectsHash = MethodTypeDesc.of(ConstantDescs.CD_int, object);

        return classFile.transformClass(model, ClassTransform.endHandler(builder -> {
            builder.withMethodBody("equals", equals, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, code -> {
                var different = code.newLabel();
                code.aload(1).ifnull(different);
                code.aload(0).invokevirtual(object, "getClass", getClass);
                code.aload(1).invokevirtual(object, "getClass", getClass);
                code.if_acmpne(different);
                code.aload(0).getfield(ROOT_DATA, "libraryId", ID);
                code.aload(1).checkcast(ROOT_DATA).getfield(ROOT_DATA, "libraryId", ID);
                code.invokestatic(OBJECTS, "equals", objectsEqual).ireturn();
                code.labelBinding(different).iconst_0().ireturn();
            });
            builder.withMethodBody("hashCode", HASH, ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL, code ->
                    code.aload(0).getfield(ROOT_DATA, "libraryId", ID)
                            .invokestatic(OBJECTS, "hashCode", objectsHash).ireturn());
        }));
    }

}
