package kz.kazdream.archmind.infrastructure.persistence;

public final class PgVectorCodec {

    private PgVectorCodec() {
    }

    public static String toCosineLiteral(float[] vector) {
        if (vector == null) {
            throw new IllegalArgumentException("vector must not be null");
        }

        StringBuilder literal = new StringBuilder(vector.length * 8).append('[');
        double norm = 0;
        for (int index = 0; index < vector.length; index++) {
            float value = vector[index];
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("vector values must be finite");
            }
            norm += (double) value * value;
            if (index > 0) {
                literal.append(',');
            }
            literal.append(value);
        }
        if (norm == 0) {
            throw new IllegalArgumentException("cosine vectors must not be zero");
        }
        return literal.append(']').toString();
    }
}
