package io.github.p0dalirius.javaopengraph;

import java.util.List;

/** The collected errors from validating a model, graph, or extension. */
public record ValidationResult(List<String> errors) {
    public ValidationResult {
        errors = List.copyOf(errors);
    }

    public boolean isValid() {
        return errors.isEmpty();
    }
}
