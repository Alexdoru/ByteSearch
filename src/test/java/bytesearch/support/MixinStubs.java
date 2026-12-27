package bytesearch.support;

/**
 * Stub copies of the Mixin and MixinExtras annotations (same package and class names, SPEC §A9), so fixtures don't
 * need the real libraries. Like the real ones, they're retained in class files but invisible at runtime.
 */
public final class MixinStubs {

    public static final String[] SOURCES = {
            """
            package org.spongepowered.asm.mixin;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS) @Target(ElementType.TYPE)
            public @interface Mixin {
                Class<?>[] value() default {};
                String[] targets() default {};
                int priority() default 1000;
                boolean remap() default true;
            }
            """,
            """
            package org.spongepowered.asm.mixin;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS) @Target(ElementType.TYPE)
            public @interface Pseudo { }
            """,
            """
            package org.spongepowered.asm.mixin;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS) @Target({ElementType.METHOD, ElementType.FIELD})
            public @interface Dynamic {
                String value() default "";
                Class<?> mixin() default void.class;
            }
            """,
            """
            package org.spongepowered.asm.mixin;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Shadow {
                String prefix() default "shadow$";
                String[] aliases() default {};
                boolean remap() default true;
            }
            """,
            """
            package org.spongepowered.asm.mixin;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Overwrite { String[] aliases() default {}; }
            """,
            """
            package org.spongepowered.asm.mixin;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Unique { }
            """,
            """
            package org.spongepowered.asm.mixin.gen;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Accessor { String value() default ""; boolean remap() default true; }
            """,
            """
            package org.spongepowered.asm.mixin.gen;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Invoker { String value() default ""; boolean remap() default true; }
            """,
            """
            package org.spongepowered.asm.mixin.injection;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface At {
                String value();
                String target() default "";
                int opcode() default -1;
                int ordinal() default -1;
                boolean remap() default true;
            }
            """,
            """
            package org.spongepowered.asm.mixin.injection;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Desc {
                String value();
                Class<?> owner() default void.class;
                Class<?>[] args() default {};
                Class<?> ret() default void.class;
            }
            """,
            """
            package org.spongepowered.asm.mixin.injection;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Inject {
                String[] method() default {};
                Desc[] target() default {};
                At[] at();
                int require() default -1;
                boolean remap() default true;
                boolean cancellable() default false;
            }
            """,
            """
            package org.spongepowered.asm.mixin.injection;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Redirect {
                String[] method() default {};
                At at();
                int require() default -1;
                boolean remap() default true;
            }
            """,
            """
            package org.spongepowered.asm.mixin.injection.callback;
            public class CallbackInfo { }
            """,
            """
            package com.llamalad7.mixinextras.injector.wrapoperation;
            import java.lang.annotation.*;
            import org.spongepowered.asm.mixin.injection.At;
            @Retention(RetentionPolicy.CLASS)
            public @interface WrapOperation {
                String[] method() default {};
                At[] at();
                int require() default -1;
                boolean remap() default true;
            }
            """,
            """
            package com.llamalad7.mixinextras.injector.wrapoperation;
            public interface Operation<R> { R call(Object... args); }
            """,
            """
            package com.llamalad7.mixinextras.sugar;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS)
            public @interface Local { int ordinal() default -1; Class<?> type() default void.class; }
            """,
            """
            package com.llamalad7.mixinextras.expression;
            import com.llamalad7.mixinextras.sugar.Local;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS) @Target(ElementType.METHOD) @Repeatable(Definitions.class)
            public @interface Definition {
                String id();
                String[] method() default {};
                String[] field() default {};
                Class<?>[] type() default {};
                Local[] local() default {};
                boolean remap() default true;
            }
            """,
            """
            package com.llamalad7.mixinextras.expression;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS) @Target(ElementType.METHOD)
            public @interface Definitions { Definition[] value(); }
            """,
            """
            package com.llamalad7.mixinextras.expression;
            import java.lang.annotation.*;
            @Retention(RetentionPolicy.CLASS) @Target(ElementType.METHOD)
            public @interface Expression { String[] value(); String id() default ""; }
            """,
    };

    private MixinStubs() {
    }
}
