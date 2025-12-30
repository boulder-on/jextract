package org.openjdk.jextract.impl;

import org.openjdk.jextract.Declaration;
import org.openjdk.jextract.JavaSourceFile;
import org.openjdk.jextract.Type;

import java.lang.constant.ClassDesc;
import java.util.ArrayList;
import java.util.List;

public class PassportTopLevelBuilder implements OutputFactory.Builder {
    private static final int DECLS_PER_HEADER_CLASS = Integer.getInteger("jextract.decls.per.header", 1000);
    public static final String PREV_SUFFIX = "#{PREV_SUFFIX}";
    private static final String SUFFIX = "#{SUFFIX}";
    private final String shared;

    private int declCount;
    private final List<SourceFileBuilder> headerBuilders = new ArrayList<>();
    private final List<SourceFileBuilder> otherBuilders = new ArrayList<>();
    private PassportHeaderFileBuilder lastHeader;
    private final ClassDesc headerDesc;

    PassportTopLevelBuilder(String packageName, String headerClassName, List<Options.Library> libs,
                            boolean useSystemLoadLibrary, String sharedClassName) {
        this.headerDesc = ClassDesc.of(packageName, headerClassName);
        shared = sharedClassName != null ?
                sharedClassName :
                headerDesc.displayName() + "$shared";

//        initSharedClass();
        initFirstHeader(libs, useSystemLoadLibrary);
    }

    private void initSharedClass() {
        SourceFileBuilder sfb = SourceFileBuilder.newSourceFile(packageName(), shared);
        PassportHeaderFileBuilder sharedHeader = initHeader(sfb, shared, null, null);
        otherBuilders.add(sfb);
        sharedHeader.emitBasicPrimitiveTypes();
        sharedHeader.emitRuntimeHelperMethods();
        sharedHeader.classEnd();
    }

    private void initFirstHeader(List<Options.Library> libs, boolean useSystemLoadLibrary) {
        String base = headerDesc.displayName();
        SourceFileBuilder sfb = SourceFileBuilder.newSourceFile(packageName(), base);
        headerBuilders.add(sfb);

        lastHeader = initHeader(
                sfb,
                base + SUFFIX,
                shared,
                base
        );
        lastHeader.emitLibaryArena();
        lastHeader.emitFirstHeaderPreamble(libs, useSystemLoadLibrary);
    }

    /**
     * Shared boilerplate: blank line + classBegin + default constructor
     */
    private PassportHeaderFileBuilder initHeader(SourceFileBuilder sfb, String classNameWithSuffix,
                                         String superClass, String extendsClass) {
        PassportHeaderFileBuilder hfb = new PassportHeaderFileBuilder(sfb, classNameWithSuffix,
                superClass, extendsClass);
        hfb.appendBlankLine();
        hfb.classBegin();
        hfb.emitDefaultConstructor();
        return hfb;
    }

    /**
     * Creates a new header file chunk
     */
    private PassportHeaderFileBuilder newHeaderChunk() {
        String base = headerDesc.displayName();
        SourceFileBuilder sfb = SourceFileBuilder.newSourceFile(packageName(), base);
        PassportHeaderFileBuilder hfb = initHeader(
                sfb,
                base + SUFFIX,
                base + PREV_SUFFIX,
                base
        );
        headerBuilders.add(sfb);
        return hfb;
    }

    public List<JavaSourceFile> toFiles() {
        lastHeader.classEnd();

        List<JavaSourceFile> files = new ArrayList<>();

        if (headerBuilders.size() == 1) {
            files.add(headerBuilders.getFirst().toFile(s -> s.replace(SUFFIX, "")));
        } else {
            // adjust suffixes so that the last header class becomes the main header class,
            // and extends all the other header classes
            int totalHeaders = headerBuilders.size();
            for (int i = 0; i < totalHeaders; i++) {
                SourceFileBuilder header = headerBuilders.get(i);
                boolean isMainHeader = (i == totalHeaders - 1); // last header is the main header
                String currentSuffix = isMainHeader ?
                        "" : // main header class, drop the suffix
                        String.format("_%d", totalHeaders - i - 1);
                String preSuffix = String.format("_%d", totalHeaders - i);
                String className = headerBuilders.getFirst().className();
                String modifier = isMainHeader ? "public " : "";

                files.add(header.toFile(currentSuffix, s ->
                        s.replace("public class " + className, modifier + "class " + className)
                                .replace(SUFFIX, currentSuffix)
                                .replace(PREV_SUFFIX, preSuffix)
                ));
            }
        }
        // add remaining builders
        files.addAll(otherBuilders.stream()
                .map(SourceFileBuilder::toFile).toList());
        return files;
    }

    public String mainHeaderClassName() {
        return headerDesc.displayName();
    }

    public String packageName() {
        return headerDesc.packageName();
    }

    @Override
    public void addVar(Declaration.Variable varTree) {
        nextHeader().addVar(varTree);
    }

    @Override
    public void addFunction(Declaration.Function funcTree) {
        nextHeader().addFunction(funcTree);
    }

    @Override
    public void addConstant(Declaration.Constant constantTree) {
        nextHeader().addConstant(constantTree);
    }

    @Override
    public void addTypedef(Declaration.Typedef typedefTree, String superClass, Type type) {
        String javaName = DeclarationImpl.JavaName.getOrThrow(typedefTree);
        if (type instanceof Type.Primitive primitive) {
            // primitive
            nextHeader().emitPrimitiveTypedef(typedefTree, primitive, javaName);
        } else if (((TypeImpl)type).isPointer()) {
            // pointer typedef
            nextHeader().emitPointerTypedef(typedefTree, javaName);
        } else {
            SourceFileBuilder sfb = SourceFileBuilder.newSourceFile(packageName(), javaName);
            TypedefBuilder.generate(sfb, sfb.className(), superClass, mainHeaderClassName(), typedefTree);
            otherBuilders.add(sfb);
        }
    }

    @Override
    public OutputFactory.Builder addStruct(Declaration.Scoped tree) {
        SourceFileBuilder sfb = SourceFileBuilder.newSourceFile(packageName(), DeclarationImpl.JavaName.getOrThrow(tree));
        otherBuilders.add(sfb);
        var structBuilder = new PassportStructBuilder(sfb, "public", sfb.className(), null, mainHeaderClassName(), tree);
        structBuilder.begin();
        return structBuilder;
    }

    @Override
    public void addFunctionalInterface(Declaration parentDecl, Type.Function funcType) {
        SourceFileBuilder sfb = SourceFileBuilder.newSourceFile(packageName(), DeclarationImpl.JavaFunctionalInterfaceName.getOrThrow(parentDecl));
        otherBuilders.add(sfb);
        FunctionalInterfaceBuilder.generate(sfb, sfb.className(), null, mainHeaderClassName(), parentDecl, funcType, false);
    }

    private PassportHeaderFileBuilder nextHeader() {
        if (declCount == DECLS_PER_HEADER_CLASS) {
            lastHeader.classEnd();
            lastHeader = newHeaderChunk();
            declCount = 1;
        } else {
            declCount++;
        }
        return lastHeader;
    }
}
