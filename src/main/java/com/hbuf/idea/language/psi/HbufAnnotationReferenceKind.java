package com.hbuf.idea.language.psi;

import org.jetbrains.annotations.Nullable;

public enum HbufAnnotationReferenceKind {
    FORMAT("verify", "format"),
    POWER("tag", "power"),
    BIND("bind", "value"),
    TABLE("db", "table");

    private final String annotation;
    private final String field;

    HbufAnnotationReferenceKind(String annotation, String field) {
        this.annotation = annotation;
        this.field = field;
    }

    public String key() {
        return annotation + ":" + field;
    }

    public static @Nullable HbufAnnotationReferenceKind of(@Nullable HbufStringElement value) {
        for (var kind : values()) {
            if (HbufUtil.checkAnnotationValue(value, kind.annotation, kind.field)) {
                return kind;
            }
        }
        return null;
    }
}
