package testfixtures;

/** Checked exception types accepted by the public mapper registration API. */
public final class ExceptionMapperCacheFixtures {
    private ExceptionMapperCacheFixtures() {
    }

    public static final class DirectFailure extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public static final class RacingFailure extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public static final class ReentrantFailure extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public static final class VariableFailure extends Exception {
        private static final long serialVersionUID = 1L;

        public VariableFailure(final String message) {
            super(message);
        }
    }

    public static final class StatefulFailure extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public static final class OneReadFailure extends Exception {
        private static final long serialVersionUID = 1L;
        private boolean read;

        public OneReadFailure(final Throwable cause) {
            super(cause);
        }

        @Override
        public Throwable getCause() {
            if (read) {
                return null;
            }
            read = true;
            return super.getCause();
        }
    }

    public static final class FailingMapperFailure extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public static final class SharedRuntimeFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public SharedRuntimeFailure(final String message) {
            super(message);
        }
    }
}
