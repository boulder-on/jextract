package org.openjdk.jextract.impl;

import org.openjdk.jextract.Declaration;
import org.openjdk.jextract.Type;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class PassportStructBuilder  extends ClassSourceBuilder implements OutputFactory.Builder {

    private final Declaration.Scoped structTree;
    private final Type structType;
    private final Deque<Declaration> nestedAnonDeclarations;

    PassportStructBuilder(SourceFileBuilder builder, String modifiers, String className,
                  ClassSourceBuilder enclosing, String runtimeHelperName, Declaration.Scoped structTree) {
        super(builder, modifiers, Kind.RECORD, className, null, enclosing, runtimeHelperName);
        this.structTree = structTree;
        this.structType = Type.declared(structTree);
        this.nestedAnonDeclarations = new ArrayDeque<>();
    }

    private String safeParameterName(String paramName) {
        return isEnclosedBySameName(paramName)? paramName + "$" : paramName;
    }

    private void pushNestedAnonDecl(Declaration anonDecl) {
        nestedAnonDeclarations.push(anonDecl);
    }

    private void popNestedAnonDecl() {
        nestedAnonDeclarations.pop();
    }

    void begin() {
        if (!inAnonymousNested()) {
            if (isNested()) {
                sourceFileBuilder().incrAlign();
            }
            appendBlankLine();
            emitDocComment(structTree);
            classRecord();
//            emitDefaultConstructor();
//            emitLayoutDecl();
        }
    }

    void classRecord() {
        String extendsExpr = "";
        if (superName != null) {
            extendsExpr = " extends " + superName;
        }
        appendLines("%1$s %2$s %3$s%4$s(", modifiers, kind.kindName, className, extendsExpr);
    }
    void recordEnd() {
         appendLines("""
            ){}
            """);
    }


    public void end() {
        if (!inAnonymousNested()) {
//            emitAsSlice();
//            emitSizeof();
//            emitAllocatorAllocate();
//            emitAllocatorAllocateArray();
//            emitReinterpret();
            recordEnd();
            if (isNested()) {
                // we are nested. Decrease align
                sourceFileBuilder().decrAlign();
            }
        } else {
            // we're in an anonymous struct which got merged into this one, return this very builder and keep it open
            popNestedAnonDecl();
        }
    }

    private boolean inAnonymousNested() {
        return !nestedAnonDeclarations.isEmpty();
    }

    @Override
    public OutputFactory.Builder addStruct(Declaration.Scoped tree) {
        if (DeclarationImpl.AnonymousStruct.isPresent(tree)) {
            //nested anon struct - merge into this builder!
            pushNestedAnonDecl(tree);
            return this;
        } else {
            PassportStructBuilder builder = new PassportStructBuilder(sourceFileBuilder(), "public static",
                    DeclarationImpl.JavaName.getOrThrow(tree), this, runtimeHelperName(), tree);
            builder.begin();
            return builder;
        }
    }

    @Override
    public void addFunctionalInterface(Declaration parentDecl, Type.Function funcType) {
        incrAlign();
        FunctionalInterfaceBuilder.generate(sourceFileBuilder(), DeclarationImpl.JavaFunctionalInterfaceName.getOrThrow(parentDecl),
                this, runtimeHelperName(), parentDecl, funcType, true);
        decrAlign();
    }

    int varOutputCount = 0;
    @Override
    public void addVar(Declaration.Variable varTree) {
        String javaName = DeclarationImpl.JavaName.getOrThrow(varTree);
        Class<?> type = Utils.carrierFor(varTree.type());
        String stype = type.getSimpleName();
        if (varOutputCount > 0)
            append(",");
        append(stype + " " + javaName);

        varOutputCount++;

//        appendBlankLine();
//        String layoutField = emitLayoutFieldDecl(varTree, javaName);
//        appendBlankLine();
//        String offsetField = emitOffsetFieldDecl(varTree, javaName);
//        if (Utils.isArray(varTree.type()) || Utils.isStructOrUnion(varTree.type())) {
//            emitSegmentGetter(javaName, varTree, offsetField, layoutField);
//            emitSegmentSetter(javaName, varTree, offsetField, layoutField);
//            int dims = Utils.dimensions(varTree.type()).size();
//            if (dims > 0) {
//                emitDimensionsFieldDecl(varTree, javaName);
//                String arrayHandle = emitArrayElementHandle(javaName, varTree, layoutField, dims);
//                IndexList indexList = IndexList.of(dims);
//                emitFieldArrayGetter(javaName, varTree, arrayHandle, offsetField, indexList);
//                emitFieldArraySetter(javaName, varTree, arrayHandle, offsetField, indexList);
//            }
//        } else if (Utils.isPointer(varTree.type()) || Utils.isPrimitive(varTree.type())) {
//            emitFieldGetter(javaName, varTree, layoutField, offsetField);
//            emitFieldSetter(javaName, varTree, layoutField, offsetField);
//        } else {
//            throw new IllegalArgumentException(String.format("Type not supported: %1$s", varTree.type()));
//        }
    }

    private List<String> prefixNamesList() {
        return nestedAnonDeclarations.stream()
                .map(d -> DeclarationImpl.AnonymousStruct.anonName((Declaration.Scoped)d))
                .toList().reversed();
    }

    private String fieldElementPaths(String nativeName) {
        StringBuilder builder = new StringBuilder();
        String prefix = "";
        for (String prefixElementName : prefixNamesList()) {
            builder.append(prefix + "groupElement(\"" + prefixElementName + "\")");
            prefix = ", ";
        }
        builder.append(prefix + "groupElement(\"" + nativeName + "\")");
        return builder.toString();
    }

    private void emitFieldDocComment(Declaration.Variable varTree, String header) {
        incrAlign();
        emitDocComment(varTree, header);
        decrAlign();
    }

    private String kindName() {
        return structTree.kind() == Declaration.Scoped.Kind.STRUCT ? "struct" : "union";
    }

    private void emitFieldGetter(String javaName, Declaration.Variable varTree, String layoutField, String offsetField) {
        String segmentParam = safeParameterName(kindName());
        Class<?> type = Utils.carrierFor(varTree.type());
        appendBlankLine();
        emitFieldDocComment(varTree, "Getter for field:");
        appendIndentedLines("""
            public static %1$s %2$s(MemorySegment %3$s) {
                return %3$s.get(%4$s, %5$s);
            }
            """, type.getSimpleName(), javaName, segmentParam, layoutField, offsetField);
    }

    private void emitFieldSetter(String javaName, Declaration.Variable varTree, String layoutField, String offsetField) {
        String segmentParam = safeParameterName(kindName());
        String valueParam = safeParameterName("fieldValue");
        Class<?> type = Utils.carrierFor(varTree.type());
        appendBlankLine();
        emitFieldDocComment(varTree, "Setter for field:");
        appendIndentedLines("""
            public static void %1$s(MemorySegment %2$s, %3$s %4$s) {
                %2$s.set(%5$s, %6$s, %4$s);
            }
            """, javaName, segmentParam, type.getSimpleName(), valueParam, layoutField, offsetField);
    }

    private void emitSegmentGetter(String javaName, Declaration.Variable varTree, String offsetField, String layoutField) {
        appendBlankLine();
        emitFieldDocComment(varTree, "Getter for field:");
        String segmentParam = safeParameterName(kindName());
        appendIndentedLines("""
            public static MemorySegment %1$s(MemorySegment %2$s) {
                return %2$s.asSlice(%3$s, %4$s.byteSize());
            }
            """,
                javaName, segmentParam, offsetField, layoutField);
    }

    private void emitSegmentSetter(String javaName, Declaration.Variable varTree, String offsetField, String layoutField) {
        appendBlankLine();
        emitFieldDocComment(varTree, "Setter for field:");
        String segmentParam = safeParameterName(kindName());
        String valueParam = safeParameterName("fieldValue");
        appendIndentedLines("""
            public static void %1$s(MemorySegment %2$s, MemorySegment %3$s) {
                MemorySegment.copy(%3$s, 0L, %2$s, %4$s, %5$s.byteSize());
            }
            """, javaName, segmentParam, valueParam, offsetField, layoutField);
    }

    private String emitArrayElementHandle(String javaName, Declaration.Variable varTree, String fieldLayoutName, int dims) {
        String arrayHandleName = String.format("%1$s$ELEM_HANDLE", javaName);
        String path = IntStream.range(0, dims)
                .mapToObj(_ -> "sequenceElement()")
                .collect(Collectors.joining(", "));
        Type elemType = Utils.typeOrElemType(varTree.type());
        if (Utils.isStructOrUnion(elemType)) {
            appendIndentedLines("""
                private static final MethodHandle %1$s = %2$s.sliceHandle(%3$s);
                """, arrayHandleName, fieldLayoutName, path);
        } else {
            appendIndentedLines("""
                private static final VarHandle %1$s = %2$s.varHandle(%3$s);
                """, arrayHandleName, fieldLayoutName, path);
        }
        return arrayHandleName;
    }

    private void emitFieldArrayGetter(String javaName, Declaration.Variable varTree, String arrayElementHandle, String offsetField, IndexList indexList) {
        String segmentParam = safeParameterName(kindName());
        Type elemType = Utils.typeOrElemType(varTree.type());
        Class<?> elemTypeCls = Utils.carrierFor(elemType);
        appendBlankLine();
        emitFieldDocComment(varTree, "Indexed getter for field:");
        if (Utils.isStructOrUnion(elemType)) {
            appendIndentedLines("""
                public static MemorySegment %1$s(MemorySegment %2$s, %3$s) {
                    try {
                        return (MemorySegment)%4$s.invokeExact(%2$s, %5$s, %6$s);
                    } catch (Error | RuntimeException ex) {
                        throw ex;
                    } catch (Throwable ex$) {
                        throw new AssertionError("should not reach here", ex$);
                    }
                }
                """, javaName, segmentParam, indexList.decl(), arrayElementHandle, offsetField, indexList.use());
        } else {
            appendIndentedLines("""
                public static %1$s %2$s(MemorySegment %3$s, %4$s) {
                    return (%1$s)%5$s.get(%3$s, %6$s, %7$s);
                }
                """, elemTypeCls.getSimpleName(), javaName, segmentParam
                    ,indexList.decl(), arrayElementHandle, offsetField, indexList.use());
        }
    }

    private void emitFieldArraySetter(String javaName, Declaration.Variable varTree, String arrayElementHandle, String offsetField, IndexList indexList) {
        String segmentParam = safeParameterName(kindName());
        String valueParam = safeParameterName("fieldValue");
        Type elemType = Utils.typeOrElemType(varTree.type());
        Class<?> elemTypeCls = Utils.carrierFor(elemType);
        appendBlankLine();
        emitFieldDocComment(varTree, "Indexed setter for field:");
        if (Utils.isStructOrUnion(elemType)) {
            appendIndentedLines("""
                public static void %1$s(MemorySegment %2$s, %3$s, MemorySegment %4$s) {
                    MemorySegment.copy(%4$s, 0L, %1$s(%2$s, %5$s), 0L, %6$s.byteSize());
                }
                """, javaName, segmentParam, indexList.decl()
                    ,valueParam, indexList.use(), layoutString(elemType));
        } else {
            appendIndentedLines("""
                public static void %1$s(MemorySegment %2$s, %3$s, %4$s %5$s) {
                    %6$s.set(%2$s, %7$s, %8$s, %5$s);
                }
                """, javaName, segmentParam, indexList.decl(), elemTypeCls.getSimpleName()
                    ,valueParam, arrayElementHandle, offsetField, indexList.use());
        }
    }

    private void emitAsSlice() {
        String arrayParam = safeParameterName("array");
        appendIndentedLines("""

            /**
             * Obtains a slice of {@code arrayParam} which selects the array element at {@code index}.
             * The returned segment has address {@code arrayParam.address() + index * layout().byteSize()}
             */
            public static MemorySegment asSlice(MemorySegment %1$s, long index) {
                return %1$s.asSlice(layout().byteSize() * index);
            }
            """, arrayParam);
    }

    private void emitSizeof() {
        appendIndentedLines("""

            /**
             * The size (in bytes) of this %1$s
             */
            public static long sizeof() { return layout().byteSize(); }
            """, kindName());
    }

    private void emitAllocatorAllocate() {
        String allocatorParam = safeParameterName("allocator");
        appendIndentedLines("""

            /**
             * Allocate a segment of size {@code layout().byteSize()} using {@code %1$s}
             */
            public static MemorySegment allocate(SegmentAllocator %1$s) {
                return %1$s.allocate(layout());
            }
            """, allocatorParam);
    }

    private void emitAllocatorAllocateArray() {
        String allocatorParam = safeParameterName("allocator");
        String elementCountParam = safeParameterName("elementCount");
        appendIndentedLines("""

            /**
             * Allocate an array of size {@code %1$s} using {@code %2$s}.
             * The returned segment has size {@code %1$s * layout().byteSize()}.
             */
            public static MemorySegment allocateArray(long %1$s, SegmentAllocator %2$s) {
                return %2$s.allocate(MemoryLayout.sequenceLayout(%1$s, layout()));
            }
            """, elementCountParam, allocatorParam);
    }

    private void emitReinterpret() {
        appendIndentedLines("""

            /**
             * Reinterprets {@code addr} using target {@code arena} and {@code cleanupAction} (if any).
             * The returned segment has size {@code layout().byteSize()}
             */
            public static MemorySegment reinterpret(MemorySegment addr, Arena arena, Consumer<MemorySegment> cleanup) {
                return reinterpret(addr, 1, arena, cleanup);
            }

            /**
             * Reinterprets {@code addr} using target {@code arena} and {@code cleanupAction} (if any).
             * The returned segment has size {@code elementCount * layout().byteSize()}
             */
            public static MemorySegment reinterpret(MemorySegment addr, long elementCount, Arena arena, Consumer<MemorySegment> cleanup) {
                return addr.reinterpret(layout().byteSize() * elementCount, arena, cleanup);
            }
            """);
    }

    private void emitLayoutDecl() {
        appendIndentedLines("""

            private static final GroupLayout $LAYOUT = %1$s;

            /**
             * The layout of this %2$s
             */
            public static final GroupLayout layout() {
                return $LAYOUT;
            }
            """, structOrUnionLayoutString(structType), kindName());
    }

    private String emitOffsetFieldDecl(Declaration.Variable field, String javaName) {
        String offsetFieldName = javaName + "$OFFSET";
        appendIndentedLines(String.format("""
            private static final long %1$s = $LAYOUT.byteOffset(%2$s);
            """,
                offsetFieldName, fieldElementPaths(field.name())));
        appendBlankLine();
        emitFieldDocComment(field, "Offset for field:");
        appendIndentedLines("""
            public static final long %1$s$offset() {
                return %2$s;
            }
            """, javaName, offsetFieldName);
        return offsetFieldName;
    }

    private String emitLayoutFieldDecl(Declaration.Variable field, String javaName) {
        String layoutFieldName = javaName + "$LAYOUT";
        String layoutType = Utils.layoutCarrierFor(field.type()).getSimpleName();
        appendIndentedLines("""
            private static final %1$s %2$s = (%1$s)$LAYOUT.select(%3$s);
            """, layoutType, layoutFieldName, fieldElementPaths(field.name()));
        appendBlankLine();
        emitFieldDocComment(field, "Layout for field:");
        appendIndentedLines("""
            public static final %1$s %2$s$layout() {
                return %3$s;
            }
            """, layoutType, javaName, layoutFieldName);
        return layoutFieldName;
    }

    private void emitDimensionsFieldDecl(Declaration.Variable field, String javaName) {
        String dimsFieldName = javaName + "$DIMS";
        List<Long> dimensions = Utils.dimensions(field.type());
        String dimsString = dimensions.stream().map(Object::toString)
                .collect(Collectors.joining(", "));
        appendIndentedLines("""

            private static long[] %1$s = { %2$s };
            """, dimsFieldName, dimsString);
        appendBlankLine();
        emitFieldDocComment(field, "Dimensions for array field:");
        appendIndentedLines("""
            public static long[] %1$s$dimensions() {
                return %2$s;
            }
            """, javaName, dimsFieldName);
    }

    private String structOrUnionLayoutString(Type type) {
        return switch (type) {
            case Type.Declared d when Utils.isStructOrUnion(type) -> structOrUnionLayoutString(0, d.tree(), 0);
            default -> throw new UnsupportedOperationException(type.toString());
        };
    }

    private static long recordMemberOffset(Declaration member) {
        if (member instanceof Declaration.Variable) {
            return DeclarationImpl.ClangOffsetOf.get(member).orElseThrow();
        } else {
            // anonymous struct
            return DeclarationImpl.AnonymousStruct.getOrThrow((Declaration.Scoped) member).offset().orElseThrow();
        }
    }

    private String structOrUnionLayoutString(long base, Declaration.Scoped scoped, int indent) {
        List<String> memberLayouts = new ArrayList<>();

        boolean isStruct = scoped.kind() == Declaration.Scoped.Kind.STRUCT;

        long align = DeclarationImpl.ClangAlignOf.getOrThrow(scoped) / 8;
        long offset = base;

        long size = 0L; // bits
        for (Declaration member : scoped.members()) {
            if (!DeclarationImpl.Skip.isPresent(member)) {
                long nextOffset = recordMemberOffset(member);
                long delta = nextOffset - offset;
                if (delta > 0) {
                    memberLayouts.add(paddingLayoutString(delta / 8, indent + 1));
                    offset += delta;
                    if (isStruct) {
                        size += delta;
                    }
                }
                String memberLayout;
                if (member instanceof Declaration.Variable var) {
                    memberLayout = layoutString(var.type(), align);
                    memberLayout = String.format("%1$s%2$s.withName(\"%3$s\")", indentString(indent + 1), memberLayout, member.name());
                } else {
                    // anon struct
                    memberLayout = structOrUnionLayoutString(offset, (Declaration.Scoped) member, indent + 1);
                }
                memberLayouts.add(memberLayout);
                // update offset and size
                long fieldSize = DeclarationImpl.ClangSizeOf.getOrThrow(member);
                if (isStruct) {
                    offset += fieldSize;
                    size += fieldSize;
                } else {
                    size = Math.max(size, DeclarationImpl.ClangSizeOf.getOrThrow(member));
                }
            }
        }
        long expectedSize = DeclarationImpl.ClangSizeOf.getOrThrow(scoped);
        if (size != expectedSize) {
            long trailPadding = isStruct ?
                    (expectedSize - size) / 8 :
                    expectedSize / 8;
            memberLayouts.add(paddingLayoutString(trailPadding, indent + 1));
        }

        String prefix = isStruct ?
                String.format("%1$sMemoryLayout.structLayout(\n", indentString(indent)) :
                String.format("%1$sMemoryLayout.unionLayout(\n", indentString(indent));
        String suffix = String.format("\n%1$s)", indentString(indent));
        String layoutString = memberLayouts.stream()
                .collect(Collectors.joining(",\n", prefix, suffix));

        // the name is only useful for clients accessing the layout, jextract doesn't care about it
        String name = scoped.name().isEmpty() ?
                DeclarationImpl.AnonymousStruct.anonName(scoped) : scoped.name();
        return String.format("%1$s.withName(\"%2$s\")", layoutString, name);
    }
}
