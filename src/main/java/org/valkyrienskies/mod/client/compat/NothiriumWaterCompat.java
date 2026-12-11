package org.valkyrienskies.mod.client.compat;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.joml.Matrix4f;

import javax.annotation.ParametersAreNonnullByDefault;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;

@ParametersAreNonnullByDefault
public class NothiriumWaterCompat {
    public static String patchShader(String source, boolean vertex) {
        String common = "ship_water_fragment.glsl";
        String declarations = "varying vec3 vs_eyePosition;\n";
        String call = "clipShipFluids(v_TexCoord, vs_eyePosition);\n";
        if (vertex) {
            common = "ship_water_vertex.glsl";
            declarations += "uniform mat4 vs_inverseProjection;\n";
            call = "vs_eyePosition = (vs_inverseProjection * gl_Position).xyz;\n"
                    + "prepareShipWater(vs_eyePosition);\n";
        }
        try (InputStream stream = NothiriumWaterCompat.class.getResourceAsStream("/assets/valkyrienskies/shaders/" + common)) {
            if (stream == null) throw new IOException("Missing ship fluid shader " + common);
            String shared = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            String patched = source.replace("#version 110", "#version 120")
                    .replace("void main() {", declarations + shared + "\nvoid main() {");
            if (vertex) {
                String position = "gl_Position = u_ModelViewProjectionMatrix * vec4(pos, 1.0);";
                if (!source.contains(position)) throw new IllegalStateException("Unrecognized Nothirium vertex shader");
                return patched.replace(position, position + "\n" + call);
            }
            return patched.replace("void main() {", "void main() {\n" + call);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not patch Nothirium fluid shader", exception);
        }
    }

    public static void copyCutoutUniforms(int source, int target) {
        FloatBuffer values = BufferUtils.createFloatBuffer(16);
        // Recover eye space from the rendered position, including each backend's camera offset.
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, values);
        new Matrix4f(values).invert().get(values);
        GL20.glUniformMatrix4(GL20.glGetUniformLocation(target, "vs_inverseProjection"), false, values);
        int count = -1;
        if (source != 0) count = GL20.glGetUniformLocation(source, "shipCount");
        if (count < 0) {
            // Other terrain views start with no ship cutouts.
            GL20.glUniform1i(GL20.glGetUniformLocation(target, "shipCount"), 0);
            return;
        }
        for (String name : new String[]{"shipCount", "clipFluids", "volumes", "fluidSprites"}) {
            GL20.glGetUniform(source, GL20.glGetUniformLocation(source, name), values);
            GL20.glUniform1i(GL20.glGetUniformLocation(target, name), (int) values.get(0));
        }
        GL20.glGetUniform(source, GL20.glGetUniformLocation(source, "volumeTextureSize"), values);
        GL20.glUniform2f(GL20.glGetUniformLocation(target, "volumeTextureSize"), values.get(0), values.get(1));
        for (int row = 0; row < 4; row++) {
            String name = "firstShipData[" + row + "]";
            GL20.glGetUniform(source, GL20.glGetUniformLocation(source, name), values);
            GL20.glUniform4f(GL20.glGetUniformLocation(target, name), values.get(0), values.get(1), values.get(2), values.get(3));
        }
    }
}
