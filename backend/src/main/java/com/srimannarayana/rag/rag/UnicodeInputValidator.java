
package com.srimannarayana.rag.rag;

/** Shared validation for user supplied Unicode text. */
public final class UnicodeInputValidator {

    private UnicodeInputValidator() {}

    public static void requireWellFormed(
            String value,
            String fieldName
    ) {
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " is required");
        }

        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);

            if (Character.isHighSurrogate(current)) {
                if (index + 1 >= value.length()
                        || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    throw new IllegalArgumentException(
                            fieldName + " contains invalid Unicode"
                    );
                }
                index++;
            } else if (Character.isLowSurrogate(current)) {
                throw new IllegalArgumentException(
                        fieldName + " contains invalid Unicode"
                );
            }
        }
    }

    public static void requireWellFormedAndWithinCodePointLimit(
            String value,
            int maximumCodePoints,
            String fieldName
    ) {
        requireWellFormed(value, fieldName);

        if (value.codePointCount(0, value.length()) > maximumCodePoints) {
            throw new IllegalArgumentException(
                    fieldName + " exceeds the maximum length of "
                            + maximumCodePoints + " Unicode code points"
            );
        }
    }
}
