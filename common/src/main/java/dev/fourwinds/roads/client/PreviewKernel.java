package dev.fourwinds.roads.client;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import static org.lwjgl.opengl.GL43.*;

/** Render-thread only. At most one in-flight buffer set per computation. */
final class PreviewKernel {
    private final String name;
    private final int[] buffers;
    private final int[] sizes;
    private int program;
    // Linked once per kernel. Repeating this query after every upload can
    // force the driver to finish earlier commands before the dispatch.
    private final java.util.Map<String, Integer> locations = new java.util.HashMap<>();
    private long fence, started;

    PreviewKernel(String name, int... sizes) {
        this.name = name;
        this.sizes = sizes;
        buffers = new int[sizes.length];
    }

    // Some launchers request a 3.2 core context even on recent hardware.
    // Use only advertised extensions in that context. Never change the game's
    // window hints, and respect an explicit LWJGL version limit.
    private static final String EXTENSIONS = """
            #version 150 core
            #extension GL_ARB_compute_shader : require
            #extension GL_ARB_shader_storage_buffer_object : require
            #extension GL_ARB_shading_language_420pack : require
            #extension GL_ARB_shader_image_load_store : require
            """;
    private static final String DOUBLES = """
            #extension GL_ARB_gpu_shader5 : require
            #extension GL_ARB_gpu_shader_fp64 : require
            """;

    private String source;

    private String source() {
        if (source == null) try (var in = PreviewKernel.class
                .getResourceAsStream("/assets/fourwindsroadworks/preview/" + name + ".comp")) {
                    if (in == null) throw new IOException("Missing " + name + ".comp");
                    source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
        return source;
    }

    // Check the shader source for FP64 use. The test also sees occurrences of "double" in comments.
    private boolean usesDoubles() { return source().contains("double"); }

    /** Check the shared requirements here. Each kernel checks its own precision and buffer limits. */
    static boolean supports(GLCapabilities gl) {
        return gl.OpenGL43 || gl.OpenGL32 && System.getProperty("org.lwjgl.opengl.maxVersion") == null
                && gl.GL_ARB_compute_shader && gl.GL_ARB_shader_storage_buffer_object
                && gl.GL_ARB_shading_language_420pack && gl.GL_ARB_shader_image_load_store
                && gl.glDispatchCompute != 0 && gl.glMemoryBarrier != 0;
    }

    boolean available() {
        var gl = GL.getCapabilities();
        if (!supports(gl) || !gl.OpenGL43 && usesDoubles() && (!gl.GL_ARB_gpu_shader5 || !gl.GL_ARB_gpu_shader_fp64))
            return false;
        return glGetInteger(GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS) >= buffers.length;
    }

    boolean submit(Runnable job) throws IOException {
        if (fence != 0) return false;
        // Do not overwrite another renderer's indexed bindings (including ranges).
        for (int i = 0; i < buffers.length; i++)
            if (glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING, i) != 0) return false;
        int previous = glGetInteger(GL_CURRENT_PROGRAM), bound = glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
        try {
            if (program == 0) initialise();
            for (int i = 0; i < buffers.length; i++)
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, i, buffers[i]);
            glUseProgram(program);
            job.run();
            // Publish both for readback and for subsequent reuse as a storage buffer.
            // A completion fence alone does not invalidate shader caches.
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT | GL_SHADER_STORAGE_BARRIER_BIT);
            fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            if (fence == 0) throw new IllegalStateException("Cannot fence " + name);
            started = System.nanoTime();
            return true;
        } finally {
            glUseProgram(previous);
            for (int i = 0; i < buffers.length; i++)
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER, i, 0);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, bound);
        }
    }

    boolean collect(Runnable job) {
        if (fence == 0) return false;
        int status = glClientWaitSync(fence, 0, 0L);
        if (status == GL_TIMEOUT_EXPIRED && System.nanoTime() - started < 1_000_000_000L) return false;
        if (status != GL_ALREADY_SIGNALED && status != GL_CONDITION_SATISFIED)
            throw new IllegalStateException(name + " fence status " + status);
        glDeleteSync(fence);
        fence = 0;
        int bound = glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
        try {
            job.run();
        } finally {
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, bound);
        }
        return true;
    }

    int uniform(String variable) {
        var known = locations.get(variable);
        if (known != null) return known;
        int location = glGetUniformLocation(program, variable);
        if (location < 0) throw new IllegalStateException(name + " missing " + variable);
        locations.put(variable, location);
        return location;
    }

    boolean has(String variable) { return source().contains(" " + variable + ";"); }

    void bind(int index) { glBindBuffer(GL_SHADER_STORAGE_BUFFER, buffers[index]); }

    private void initialise() throws IOException {
        String code = source();
        if (!GL.getCapabilities().OpenGL43) {
            if (!code.startsWith("#version 430 core") || code.indexOf('\n') < 0)
                throw new IOException("Unexpected shader version in " + name + ".comp");
            code = EXTENSIONS + (usesDoubles() ? DOUBLES : "") + code.substring(code.indexOf('\n') + 1);
        }
        int shader = glCreateShader(GL_COMPUTE_SHADER);
        if (shader == 0) throw new IllegalStateException("Cannot create " + name);
        try {
            glShaderSource(shader, code);
            glCompileShader(shader);
            if (glGetShaderi(shader, GL_COMPILE_STATUS) == GL_FALSE)
                throw new IllegalStateException(glGetShaderInfoLog(shader));
            program = glCreateProgram();
            if (program == 0) throw new IllegalStateException("Cannot create " + name + " program");
            glAttachShader(program, shader);
            glLinkProgram(program);
            if (glGetProgrami(program, GL_LINK_STATUS) == GL_FALSE)
                throw new IllegalStateException(glGetProgramInfoLog(program));
        } finally {
            glDeleteShader(shader);
        }
        for (int i = 0; i < buffers.length; i++) {
            buffers[i] = glGenBuffers();
            if (buffers[i] == 0) throw new IllegalStateException("Cannot create " + name + " buffer");
            bind(i);
            glBufferData(GL_SHADER_STORAGE_BUFFER, sizes[i], GL_DYNAMIC_COPY);
            if (glGetBufferParameteri(GL_SHADER_STORAGE_BUFFER, GL_BUFFER_SIZE) != sizes[i])
                throw new IllegalStateException("Cannot allocate " + name + " buffer");
        }
    }

    void close() {
        if (fence != 0) glDeleteSync(fence);
        fence = 0;
        for (int i = 0; i < buffers.length; i++) {
            if (buffers[i] != 0) glDeleteBuffers(buffers[i]);
            buffers[i] = 0;
        }
        if (program != 0) glDeleteProgram(program);
        program = 0;
        locations.clear();
    }
}
