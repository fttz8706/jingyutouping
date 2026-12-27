package android.opengl;
import java.nio.Buffer;

/** No pixels are generated. The harness tests scheduling and surface ownership. */
public final class GLES20 {
    public static int glCreateProgram() { return 1; }
    public static int glCreateShader(int type) { return 1; }
    public static void glShaderSource(int shader, String code) {}
    public static void glCompileShader(int shader) {}
    public static void glGetShaderiv(int shader, int param, int[] status, int i) { status[i] = 1; }
    public static void glAttachShader(int program, int shader) {}
    public static void glDeleteShader(int shader) {}
    public static void glLinkProgram(int program) {}
    public static void glGetProgramiv(int program, int param, int[] status, int i) { status[i] = 1; }
    public static int glGetAttribLocation(int program, String name) { return 1; }
    public static int glGetUniformLocation(int program, String name) { return 1; }
    public static void glGenTextures(int count, int[] texture, int i) { texture[i] = 1; }
    public static void glBindTexture(int type, int tex) {}
    public static void glTexParameteri(int type, int key, int value) {}
    public static void glViewport(int x, int y, int w, int h) {}
    public static void glClear(int mask) {}
    public static void glUseProgram(int id) {}
    public static void glActiveTexture(int tex) {}
    public static void glUniformMatrix4fv(int id, int count, boolean transpose, float[] values, int offset) {}
    public static void glEnableVertexAttribArray(int id) {}
    public static void glDisableVertexAttribArray(int id) {}
    public static void glVertexAttribPointer(int id, int size, int type, boolean normalized, int stride, Buffer buffer) {}
    public static void glDrawArrays(int type, int first, int count) {}
}
