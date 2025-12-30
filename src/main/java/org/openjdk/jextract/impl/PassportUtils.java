package org.openjdk.jextract.impl;

import org.openjdk.jextract.Declaration;
import org.openjdk.jextract.Type;
import org.openjdk.jextract.clang.Cursor;
import org.openjdk.jextract.clang.CursorKind;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.foreign.*;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class PassportUtils {
    static boolean isFlattenable(Cursor c) {
        return c.isAnonymousStruct() || c.kind() == CursorKind.FieldDecl;
    }

    /*
     * FIXME: when we add jdk.compiler dependency from jdk.jextract module, revisit
     * the following. The following methods 'quote', 'quote' and 'isPrintableAscii'
     * are from javac source. See also com.sun.tools.javac.util.Convert.java.
     */

    /**
     * Escapes each character in a string that has an escape sequence or
     * is non-printable ASCII.  Leaves non-ASCII characters alone.
     */
    static String quote(String s) {
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            buf.append(quote(s.charAt(i)));
        }
        return buf.toString();
    }

    /**
     * Escapes a character if it has an escape sequence or is
     * non-printable ASCII.  Leaves non-ASCII characters alone.
     */
    static String quote(char ch) {
        switch (ch) {
            case '\b':
                return "\\b";
            case '\f':
                return "\\f";
            case '\n':
                return "\\n";
            case '\r':
                return "\\r";
            case '\t':
                return "\\t";
            case '\'':
                return "\\'";
            case '\"':
                return "\\\"";
            case '\\':
                return "\\\\";
            default:
                return (isPrintableAscii(ch))
                        ? String.valueOf(ch)
                        : String.format("\\u%04x", (int) ch);
        }
    }

    static void forEachNested(Declaration declaration, Consumer<Declaration> nestedDeclAction) {
        DeclarationImpl.NestedDeclarations.get(declaration).ifPresent(decls ->
                decls.forEach(nestedDeclAction));
    }

    static boolean isStructOrUnion(Declaration declaration) {
        return declaration instanceof Declaration.Scoped scoped &&
                (scoped.kind() == Declaration.Scoped.Kind.STRUCT ||
                        scoped.kind() == Declaration.Scoped.Kind.UNION);
    }

    static boolean isEnum(Declaration declaration) {
        return declaration instanceof Declaration.Scoped scoped &&
                scoped.kind() == Declaration.Scoped.Kind.ENUM;
    }

    static boolean isArray(Type type) {
        return switch (type) {
            case Type.Array _ -> true;
            case Type.Delegated delegated when delegated.kind() == Type.Delegated.Kind.TYPEDEF ->
                    isArray(delegated.type());
            default -> false;
        };
    }

    static boolean isEnum(Type type) {
        return switch (type) {
            case Type.Declared declared -> isEnum(declared.tree());
            case Type.Delegated delegated when delegated.kind() == Type.Delegated.Kind.TYPEDEF ->
                    isEnum(delegated.type());
            default -> false;
        };
    }

    static boolean isStructOrUnion(Type type) {
        return structOrUnionDecl(type) != null;
    }

    static Declaration.Scoped structOrUnionDecl(Type type) {
        return switch (type) {
            case Type.Declared declared when isStructOrUnion(declared.tree()) -> declared.tree();
            case Type.Delegated delegated when delegated.kind() == Type.Delegated.Kind.TYPEDEF ->
                    structOrUnionDecl(delegated.type());
            default -> null;
        };
    }

    static boolean isPointer(Type type) {
        return switch (type) {
            case Type.Delegated delegated when delegated.kind() == Type.Delegated.Kind.TYPEDEF ->
                    isPointer(delegated.type());
            case Type.Delegated delegated when delegated.kind() == Type.Delegated.Kind.POINTER -> true;
            default -> false;
        };
    }

    static boolean isPrimitive(Type type) {
        return switch (type) {
            case Type.Declared declared when declared.tree().kind() == Declaration.Scoped.Kind.ENUM -> true;
            case Type.Delegated delegated when delegated.kind() != Type.Delegated.Kind.POINTER ->
                    isPrimitive(delegated.type());
            case Type.Primitive _ -> true;
            default -> false;
        };
    }

    static Type.Function getAsFunctionPointer(Type type) {
        return switch (type) {
            case Type.Delegated delegated when delegated.kind() == Type.Delegated.Kind.POINTER ->
                    getAsFunctionPointer(delegated.type());
            case Type.Function function -> function;
            default -> null;
        };
    }

    static Type.Primitive getAsSignedOrUnsigned(Type type) {
        if (type instanceof Type.Delegated delegated &&
                delegated.type() instanceof Type.Primitive primitive) {
            var kind = delegated.kind();
            if (kind == Type.Delegated.Kind.SIGNED ||
                    kind == Type.Delegated.Kind.UNSIGNED) {
                return primitive;
            }
        }
        return null;
    }

    static List<Long> dimensions(Type type) {
        List<Long> dims = new ArrayList<>();
        while (type instanceof Type.Array array) {
            if (array.elementCount().isEmpty()) return List.of();
            dims.add(array.elementCount().getAsLong());
            type = array.elementType();
        }
        return dims;
    }

    static Type typeOrElemType(Type type) {
        return switch (type) {
            case Type.Array array -> typeOrElemType(array.elementType());
            default -> type;
        };
    }

    /**
     * Is a character printable ASCII?
     */
    private static boolean isPrintableAscii(char ch) {
        return ch >= ' ' && ch <= '~';
    }

    static class MyLoader extends ClassLoader
    {
        Class load(String name, byte[] data)
        {
            return defineClass(name, data, 0, data.length);
        }
    }

    public static Class<?> passportCarrierFor(Type.Primitive p) {
        return switch (p.kind()) {
            case Void -> void.class;
            case Bool -> boolean.class;
            case Char -> char.class;
            case Short -> short.class;
            case Int -> int.class;
            case Long -> TypeImpl.IS_WINDOWS ? int.class : long.class;
            case LongLong -> long.class;
            case Float -> float.class;
            case Double -> double.class;
            case LongDouble -> {
                if (TypeImpl.IS_WINDOWS) {
                    yield (Class<?>) double.class;
                } else {
                    throw new UnsupportedOperationException(p.toString());
                }
            }
            default -> throw new UnsupportedOperationException(p.toString());
        };
    }

    public static Class<?> carrierFor(Type type) {
        return switch (type) {
            case Type.Array _ -> MemorySegment.class;
            case Type.Primitive p -> passportCarrierFor(p);
            case Type.Declared declared -> {
                if (declared.tree().kind() == Declaration.Scoped.Kind.ENUM)
                    yield carrierFor(DeclarationImpl.ClangEnumType.get(declared.tree()).get());
                if (declared.tree().kind() == Declaration.Scoped.Kind.STRUCT)
                {
                    var name = declared.tree().getAttribute(DeclarationImpl.JavaName.class);
                    if (name.isPresent())
                    {
                        String recName = name.get().names().getFirst();
                        var thisClassDesc = ClassDesc.of("", recName);
                        var classbytes = ClassFile.of().build(thisClassDesc, classBuilder -> {});
                        yield new MyLoader().load(recName, classbytes);
                    }
                }

                yield MemorySegment.class;
            }
            case Type.Delegated delegated ->
                    {
                        if (delegated.kind() == Type.Delegated.Kind.POINTER)
                        {
                            var carrier = carrierFor(delegated.type());
                            if (carrier == void.class)
                                yield Pointer.class;
                            else if (carrier == char.class)
                                yield String.class;
                            else
                                yield carrier.arrayType();
                        }
                        else
                            yield carrierFor(delegated.type());
                    }
            case Type.Function _ -> MemorySegment.class;
            default -> throw new UnsupportedOperationException(type.toString());
        };
    }

    public static Class<?> carrierFor(Type.Primitive p) {
        return switch (p.kind()) {
            case Void -> void.class;
            case Bool -> boolean.class;
            case Char -> byte.class;
            case Short -> short.class;
            case Int -> int.class;
            case Long -> TypeImpl.IS_WINDOWS ? int.class : long.class;
            case LongLong -> long.class;
            case Float -> float.class;
            case Double -> double.class;
            case LongDouble -> {
                if (TypeImpl.IS_WINDOWS) {
                    yield (Class<?>) double.class;
                } else {
                    throw new UnsupportedOperationException(p.toString());
                }
            }
            default -> throw new UnsupportedOperationException(p.toString());
        };
    }

    public static Class<?> layoutCarrierFor(Type t) {
        return switch (t) {
            case Type.Array _ -> SequenceLayout.class;
            case Type.Delegated delegated when delegated.kind() == Type.Delegated.Kind.POINTER -> AddressLayout.class;
            case Type.Delegated delegated -> layoutCarrierFor(delegated.type());
            case Type.Primitive primitive -> {
                Class<?> clazz = carrierFor(primitive);
                yield CARRIERS_TO_LAYOUT_CARRIERS.get(clazz);
            }
            case Type.Declared declared when isStructOrUnion(declared) -> GroupLayout.class;
            case Type.Declared declared when isEnum(declared) -> layoutCarrierFor(DeclarationImpl.ClangEnumType.get(declared.tree()).get());
            default -> throw new UnsupportedOperationException(t.toString());
        };
    }

    static final Map<Class<?>, Class<?>> CARRIERS_TO_LAYOUT_CARRIERS = Map.of(
            byte.class, ValueLayout.OfByte.class,
            boolean.class, ValueLayout.OfBoolean.class,
            char.class, ValueLayout.OfChar.class,
            short.class, ValueLayout.OfShort.class,
            int.class, ValueLayout.OfInt.class,
            float.class, ValueLayout.OfFloat.class,
            long.class, ValueLayout.OfLong.class,
            double.class, ValueLayout.OfDouble.class
    );

    public static MethodType methodTypeFor(Type.Function type) {
        return MethodType.methodType(
                carrierFor(type.returnType()),
                type.argumentTypes().stream().map(PassportUtils::carrierFor).toList()
        );
    }
}
