package com.apexcut.editor.engine

import android.opengl.GLES20
import android.util.Log

/**
 * Hardware-accelerated GLSL ES 2.0 shader suite for ApexCut Pro:
 *  - Transform / Motion vertex shader (pos, scale, rotation, flip, aspect fit)
 *  - Optical-Flow & Frame-Blending slow-motion dual-texture interpolation
 *  - Lumetri-style Color Grading (Exposure, Contrast, Highlights, Shadows, Whites, Blacks,
 *    Saturation, Vibrance, Temperature, Tint, Vignette)
 *  - YCbCr Chroma Key with similarity, feather smoothness, and spill suppression
 *  - FX: 9-tap Blur, Unsharp Sharpen, Glitch (RGB split + scanlines), Film Grain
 *  - Transitions: Cross Dissolve, Dip Black/White, Slide L/R, Linear Wipe, Zoom Dissolve
 *  - Full multi-track Blend Modes (Normal, Screen, Multiply, Overlay, Add, Darken, Lighten)
 *  - Procedural demo pattern renderer (Sunset drone, Cyber grid, Green-screen chroma subject)
 */
object GlShaders {

    private const val TAG = "ApexCutGL"

    const val VERTEX_SHADER = """
        attribute vec4 aPosition;
        attribute vec2 aTexCoord;
        uniform mat4 uMvpMatrix;
        uniform mat4 uTexMatrix;
        varying vec2 vTexCoord;
        varying vec2 vScreenUv;
        void main() {
            gl_Position = uMvpMatrix * aPosition;
            vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            vScreenUv = gl_Position.xy * 0.5 + 0.5;
        }
    """

    const val PASSTHROUGH_FRAGMENT = """
        precision mediump float;
        varying vec2 vTexCoord;
        uniform sampler2D uTexture;
        void main() {
            gl_FragColor = texture2D(uTexture, vTexCoord);
        }
    """

    /**
     * Multi-effect compositing shader for regular 2D textures (decoded images, titles,
     * cached/interpolated video frames, or procedural demo layers).
     * Supports dual-texture Frame Blending and Optical Flow slow-motion motion-vector warping!
     */
    const val COMPOSITE_2D_FRAGMENT = """
        precision highp float;
        varying vec2 vTexCoord;
        varying vec2 vScreenUv;

        uniform sampler2D uBaseTex;       // Accumulated background framebuffer
        uniform sampler2D uLayerTexA;     // Current clip frame A
        uniform sampler2D uLayerTexB;     // Next clip frame B (for slow-mo interpolation)
        uniform vec2 uTexelSize;          // 1.0 / layer resolution

        // Slow-motion time interpolation
        uniform int uInterpMode;          // 0=sampling, 1=blending, 2=optical flow
        uniform float uBlendAlpha;        // [0..1] phase between A and B

        // Opacity & Transition
        uniform float uOpacity;
        uniform int uBlendMode;           // 0=normal,1=screen,2=multiply,3=overlay,4=add,5=darken,6=lighten
        uniform int uTransitionType;      // 0=none,1=dissolve,2=dipBlack,3=dipWhite,4=slideL,5=slideR,6=wipe,7=zoom
        uniform float uTransitionProgress;// 0..1 (1 = fully visible)
        uniform float uTimeSec;

        // Lumetri Color Grading
        uniform int uColorEnabled;
        uniform float uExposure;
        uniform float uContrast;
        uniform float uHighlights;
        uniform float uShadows;
        uniform float uWhites;
        uniform float uBlacks;
        uniform float uSaturation;
        uniform float uVibrance;
        uniform float uTemperature;
        uniform float uTint;
        uniform float uVignette;

        // Effects
        uniform float uBlur;
        uniform float uSharpen;
        uniform float uGlitch;
        uniform float uGrain;

        // Chroma Key
        uniform int uChromaEnabled;
        uniform vec3 uChromaColor;
        uniform float uChromaSim;
        uniform float uChromaSmooth;
        uniform float uChromaSpill;

        float luma(vec3 c) {
            return dot(c, vec3(0.2126, 0.7152, 0.0722));
        }

        float hash21(vec2 p) {
            p = fract(p * vec2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        // Optical-flow inspired Lucas-Kanade bidirectional motion-vector warping
        vec4 sampleOpticalFlow(vec2 uv, float alpha) {
            if (uInterpMode == 0 || alpha <= 0.002) {
                return texture2D(uLayerTexA, uv);
            }
            vec4 colA = texture2D(uLayerTexA, uv);
            vec4 colB = texture2D(uLayerTexB, uv);
            if (uInterpMode == 1) {
                return mix(colA, colB, alpha);
            }

            // Compute spatial gradients & temporal difference over local neighborhood
            vec2 dx = vec2(uTexelSize.x * 2.0, 0.0);
            vec2 dy = vec2(0.0, uTexelSize.y * 2.0);
            float iA = luma(colA.rgb);
            float iB = luma(colB.rgb);
            float it = iB - iA;

            float ix = 0.5 * (luma(texture2D(uLayerTexA, uv + dx).rgb) - luma(texture2D(uLayerTexA, uv - dx).rgb));
            float iy = 0.5 * (luma(texture2D(uLayerTexA, uv + dy).rgb) - luma(texture2D(uLayerTexA, uv - dy).rgb));

            float gradMag = ix * ix + iy * iy + 0.004;
            vec2 flow = -it * vec2(ix, iy) / gradMag;
            // Clamp maximum displacement to avoid tearing on sharp cuts
            vec2 maxShift = uTexelSize * 12.0;
            flow = clamp(flow * uTexelSize * 6.0, -maxShift, maxShift);

            vec2 uvA = clamp(uv - flow * alpha, vec2(0.001), vec2(0.999));
            vec2 uvB = clamp(uv + flow * (1.0 - alpha), vec2(0.001), vec2(0.999));
            vec4 wA = texture2D(uLayerTexA, uvA);
            vec4 wB = texture2D(uLayerTexB, uvB);

            // Reduce warping if temporal error is extreme (scene cut fallback)
            float diff = abs(luma(wA.rgb) - luma(wB.rgb));
            float confidence = clamp(1.0 - diff * 1.4, 0.0, 1.0);
            vec4 flowBlend = mix(wA, wB, alpha);
            vec4 linBlend = mix(colA, colB, alpha);
            return mix(linBlend, flowBlend, confidence);
        }

        vec4 sampleWithEffects(vec2 uv) {
            vec2 sUv = uv;
            if (uGlitch > 0.01) {
                float band = floor(sUv.y * 28.0);
                float shift = (hash21(vec2(band, floor(uTimeSec * 24.0))) - 0.5) * 0.06 * uGlitch;
                float spike = step(0.82, hash21(vec2(floor(uTimeSec * 12.0), band)));
                sUv.x += shift * spike;
            }
            sUv = clamp(sUv, vec2(0.0), vec2(1.0));

            vec4 baseCol = sampleOpticalFlow(sUv, uBlendAlpha);

            if (uGlitch > 0.01) {
                float rgbSplit = 0.012 * uGlitch;
                baseCol.r = sampleOpticalFlow(clamp(sUv + vec2(rgbSplit, 0.0), 0.0, 1.0), uBlendAlpha).r;
                baseCol.b = sampleOpticalFlow(clamp(sUv - vec2(rgbSplit, 0.0), 0.0, 1.0), uBlendAlpha).b;
            }

            if (uBlur > 0.01) {
                vec2 stepPx = uTexelSize * (1.5 + uBlur * 9.0);
                vec4 acc = baseCol * 0.24;
                acc += sampleOpticalFlow(clamp(sUv + vec2(stepPx.x, 0.0), 0.0, 1.0), uBlendAlpha) * 0.12;
                acc += sampleOpticalFlow(clamp(sUv - vec2(stepPx.x, 0.0), 0.0, 1.0), uBlendAlpha) * 0.12;
                acc += sampleOpticalFlow(clamp(sUv + vec2(0.0, stepPx.y), 0.0, 1.0), uBlendAlpha) * 0.12;
                acc += sampleOpticalFlow(clamp(sUv - vec2(0.0, stepPx.y), 0.0, 1.0), uBlendAlpha) * 0.12;
                acc += sampleOpticalFlow(clamp(sUv + stepPx, 0.0, 1.0), uBlendAlpha) * 0.07;
                acc += sampleOpticalFlow(clamp(sUv - stepPx, 0.0, 1.0), uBlendAlpha) * 0.07;
                acc += sampleOpticalFlow(clamp(sUv + vec2(stepPx.x, -stepPx.y), 0.0, 1.0), uBlendAlpha) * 0.07;
                acc += sampleOpticalFlow(clamp(sUv + vec2(-stepPx.x, stepPx.y), 0.0, 1.0), uBlendAlpha) * 0.07;
                baseCol = acc;
            }

            if (uSharpen > 0.01) {
                vec2 sp = uTexelSize * 1.4;
                vec3 n = sampleOpticalFlow(clamp(sUv + vec2(0.0, sp.y), 0.0, 1.0), uBlendAlpha).rgb;
                vec3 s = sampleOpticalFlow(clamp(sUv - vec2(0.0, sp.y), 0.0, 1.0), uBlendAlpha).rgb;
                vec3 e = sampleOpticalFlow(clamp(sUv + vec2(sp.x, 0.0), 0.0, 1.0), uBlendAlpha).rgb;
                vec3 w = sampleOpticalFlow(clamp(sUv - vec2(sp.x, 0.0), 0.0, 1.0), uBlendAlpha).rgb;
                vec3 sharp = baseCol.rgb * (1.0 + 4.0 * uSharpen) - (n + s + e + w) * uSharpen;
                baseCol.rgb = clamp(sharp, 0.0, 1.0);
            }
            return baseCol;
        }

        vec3 applyColorGrade(vec3 c, vec2 uv) {
            if (uColorEnabled == 0) return c;
            // Exposure (EV stops)
            c *= pow(2.0, uExposure);
            // Temperature & Tint
            c.r += uTemperature * 0.14;
            c.b -= uTemperature * 0.14;
            c.g += uTint * 0.10;
            // Contrast around mid-gray
            float cFactor = 1.0 + uContrast * 0.85;
            c = (c - 0.5) * cFactor + 0.5;
            // Highlights / Shadows / Whites / Blacks
            float y = luma(clamp(c, 0.0, 1.0));
            float hiMask = smoothstep(0.45, 1.0, y);
            float shMask = 1.0 - smoothstep(0.0, 0.55, y);
            c += uHighlights * 0.25 * hiMask;
            c += uShadows * 0.25 * shMask;
            c = c + uBlacks * 0.15 * (1.0 - y) + uWhites * 0.15 * y;
            // Saturation & Vibrance
            float gray = luma(clamp(c, 0.0, 1.0));
            float satBoost = uSaturation;
            float maxC = max(c.r, max(c.g, c.b));
            float minC = min(c.r, min(c.g, c.b));
            float vibMask = 1.0 - clamp(maxC - minC, 0.0, 1.0);
            satBoost += uVibrance * vibMask * 0.65;
            c = mix(vec3(gray), c, max(0.0, satBoost));
            // Vignette
            if (uVignette > 0.005) {
                float d = length(uv - vec2(0.5)) * 1.414;
                c *= 1.0 - uVignette * smoothstep(0.45, 1.15, d);
            }
            return clamp(c, 0.0, 1.0);
        }

        vec2 rgbToCbCr(vec3 c) {
            float cb = -0.168736 * c.r - 0.331264 * c.g + 0.5 * c.b;
            float cr =  0.5 * c.r - 0.418688 * c.g - 0.081312 * c.b;
            return vec2(cb, cr);
        }

        vec4 applyChromaKey(vec4 col) {
            if (uChromaEnabled == 0) return col;
            vec2 keyCbCr = rgbToCbCr(uChromaColor);
            vec2 pixCbCr = rgbToCbCr(col.rgb);
            float dist = distance(pixCbCr, keyCbCr);
            float mask = smoothstep(uChromaSim, uChromaSim + max(uChromaSmooth, 0.001), dist);
            col.a *= mask;
            // Spill suppression (pulls dominant green/blue down toward luminance)
            if (uChromaSpill > 0.01) {
                float spillAmount = (1.0 - smoothstep(uChromaSim, uChromaSim + uChromaSmooth + 0.25, dist)) * uChromaSpill;
                float avgRB = 0.5 * (col.r + col.b);
                if (uChromaColor.g > uChromaColor.r && uChromaColor.g > uChromaColor.b) {
                    col.g = mix(col.g, min(col.g, avgRB + 0.04), spillAmount);
                } else if (uChromaColor.b > uChromaColor.r && uChromaColor.b > uChromaColor.g) {
                    col.b = mix(col.b, min(col.b, 0.5 * (col.r + col.g) + 0.04), spillAmount);
                }
            }
            return col;
        }

        vec3 applyBlend(vec3 dst, vec3 src, int mode) {
            if (mode == 1) return 1.0 - (1.0 - dst) * (1.0 - src);         // Screen
            if (mode == 2) return dst * src;                                // Multiply
            if (mode == 3) {                                                // Overlay
                vec3 lo = 2.0 * dst * src;
                vec3 hi = 1.0 - 2.0 * (1.0 - dst) * (1.0 - src);
                return vec3(
                    dst.r < 0.5 ? lo.r : hi.r,
                    dst.g < 0.5 ? lo.g : hi.g,
                    dst.b < 0.5 ? lo.b : hi.b
                );
            }
            if (mode == 4) return min(dst + src, vec3(1.0));                // Add
            if (mode == 5) return min(dst, src);                            // Darken
            if (mode == 6) return max(dst, src);                            // Lighten
            return src;                                                     // Normal
        }

        void main() {
            vec2 sampleUv = vTexCoord;
            float transAlpha = 1.0;
            float p = clamp(uTransitionProgress, 0.0, 1.0);
            vec4 baseBg = texture2D(uBaseTex, clamp(vScreenUv, 0.0, 1.0));

            if (uTransitionType == 1) { // Cross Dissolve
                transAlpha = p;
            } else if (uTransitionType == 4) { // Slide Left
                sampleUv.x -= (1.0 - p);
                if (sampleUv.x < 0.0 || sampleUv.x > 1.0) { gl_FragColor = baseBg; return; }
            } else if (uTransitionType == 5) { // Slide Right
                sampleUv.x += (1.0 - p);
                if (sampleUv.x < 0.0 || sampleUv.x > 1.0) { gl_FragColor = baseBg; return; }
            } else if (uTransitionType == 6) { // Linear Wipe
                if (sampleUv.x > p) { gl_FragColor = baseBg; return; }
            } else if (uTransitionType == 7) { // Zoom Dissolve
                float z = mix(1.45, 1.0, p);
                sampleUv = (sampleUv - 0.5) / z + 0.5;
                transAlpha = p;
            }

            if (sampleUv.x < 0.0 || sampleUv.x > 1.0 || sampleUv.y < 0.0 || sampleUv.y > 1.0) {
                gl_FragColor = baseBg;
                return;
            }

            vec4 fg = sampleWithEffects(sampleUv);
            fg.rgb = applyColorGrade(fg.rgb, sampleUv);

            if (uGrain > 0.01) {
                float n = (hash21(vScreenUv * 800.0 + uTimeSec * 31.7) - 0.5) * 0.18 * uGrain;
                fg.rgb = clamp(fg.rgb + vec3(n), 0.0, 1.0);
            }

            fg = applyChromaKey(fg);

            if (uTransitionType == 2) { // Dip to Black
                fg.rgb *= p;
                transAlpha = 1.0;
            } else if (uTransitionType == 3) { // Dip to White
                fg.rgb = mix(vec3(1.0), fg.rgb, p);
                transAlpha = 1.0;
            }

            float finalAlpha = clamp(fg.a * uOpacity * transAlpha, 0.0, 1.0);
            vec3 blended = applyBlend(baseBg.rgb, fg.rgb, uBlendMode);
            gl_FragColor = vec4(mix(baseBg.rgb, blended, finalAlpha), max(baseBg.a, finalAlpha));
        }
    """

    /**
     * Procedural GPU demo footage generator so the sample Premiere-style project plays smoothly
     * at 60fps right out of the box (Sunset drone landscape, Cyber neon motion grid,
     * and Green-Screen Chroma subject for demonstrating real-time Chroma Keying!).
     */
    const val DEMO_PATTERN_FRAGMENT = """
        precision highp float;
        varying vec2 vTexCoord;
        uniform int uVariant;
        uniform float uTimeSec;

        void main() {
            vec2 uv = vTexCoord;
            if (uVariant == 1) {
                // Cinematic Sunset Ocean Aerial
                float horizon = 0.44 + 0.02 * sin(uTimeSec * 0.6);
                vec3 sky = mix(vec3(0.96, 0.42, 0.20), vec3(0.10, 0.14, 0.34), smoothstep(horizon, 1.0, uv.y));
                vec2 sunPos = vec2(0.5 + 0.06 * sin(uTimeSec * 0.3), horizon + 0.12);
                float sun = smoothstep(0.11, 0.02, length((uv - sunPos) * vec2(1.77, 1.0)));
                sky += vec3(1.0, 0.85, 0.45) * sun * 0.95;

                // Subtle rolling mountain silhouettes
                float mtn = horizon + 0.06 * sin(uv.x * 7.0 + uTimeSec * 0.18) + 0.03 * cos(uv.x * 16.0);
                vec3 water = mix(vec3(0.06, 0.12, 0.24), vec3(0.95, 0.48, 0.24), smoothstep(0.0, horizon, uv.y) * 0.55);
                float ripple = 0.04 * sin(uv.y * 95.0 - uTimeSec * 4.0 + sin(uv.x * 20.0));
                float glint = exp(-pow((uv.x - sunPos.x) * 8.0, 2.0)) * smoothstep(0.0, horizon, uv.y);
                water += vec3(1.0, 0.72, 0.32) * (glint * 0.55 + ripple);

                vec3 col = uv.y > horizon ? sky : water;
                if (uv.y > horizon && uv.y < mtn) col = vec3(0.08, 0.09, 0.14);
                gl_FragColor = vec4(col, 1.0);
            } else if (uVariant == 2) {
                // Cyber Neon Motion Grid (showcases smooth slow-motion & optical flow!)
                vec2 p = uv - 0.5;
                vec3 col = mix(vec3(0.03, 0.02, 0.10), vec3(0.18, 0.04, 0.26), smoothstep(-0.3, 0.5, p.y));
                if (uv.y < 0.52) {
                    float z = 1.0 / (0.54 - uv.y);
                    float gx = abs(fract((uv.x - 0.5) * z * 1.6) - 0.5);
                    float gy = abs(fract(z * 0.45 - uTimeSec * 1.4) - 0.5);
                    float grid = smoothstep(0.07, 0.0, min(gx, gy));
                    col += mix(vec3(0.0, 0.9, 1.0), vec3(1.0, 0.15, 0.7), uv.y * 2.0) * grid * 0.9;
                }
                // Orbiting luminous sphere
                vec2 orb = vec2(0.5 + 0.24 * cos(uTimeSec * 1.6), 0.62 + 0.09 * sin(uTimeSec * 3.2));
                float d = length((uv - orb) * vec2(1.77, 1.0));
                col += vec3(0.25, 0.95, 1.0) * exp(-d * 10.0);
                col += vec3(1.0, 0.45, 0.85) * smoothstep(0.09, 0.075, d);
                gl_FragColor = vec4(col, 1.0);
            } else {
                // Green-Screen Subject (perfect for testing real-time Chroma Key!)
                vec3 bgGreen = vec3(0.0, 0.78, 0.32);
                vec2 p = (uv - 0.5) * vec2(1.77, 1.0);
                // Animated floating geometric emblem + subject ring
                float pulse = 1.0 + 0.06 * sin(uTimeSec * 3.0);
                float body = length(p - vec2(0.0, 0.06 * sin(uTimeSec * 2.0)));
                vec3 col = bgGreen;
                if (body < 0.28 * pulse) {
                    float rim = smoothstep(0.28 * pulse, 0.22 * pulse, body);
                    vec3 inner = mix(vec3(0.18, 0.55, 0.98), vec3(0.68, 0.32, 0.98), uv.y);
                    // Crisp inner emblem ring
                    float ring = abs(body - 0.16 * pulse);
                    inner = mix(inner, vec3(1.0, 0.92, 0.35), smoothstep(0.025, 0.008, ring));
                    col = mix(bgGreen, inner, rim);
                }
                gl_FragColor = vec4(col, 1.0);
            }
        }
    """

    /**
     * Converts Android hardware SurfaceTexture (samplerExternalOES) into a standard RGBA 2D texture
     * so all downstream shaders (Optical Flow, Color Grade, Chroma Key, Blend Modes) work uniformly.
     */
    const val OES_TO_2D_FRAGMENT = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        varying vec2 vTexCoord;
        uniform samplerExternalOES uExternalTex;
        void main() {
            gl_FragColor = texture2D(uExternalTex, vTexCoord);
        }
    """

    fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            Log.e(TAG, "Shader compile error: $log")
            GLES20.glDeleteShader(shader)
            throw RuntimeException("GLSL compile error: $log")
        }
        return shader
    }

    fun linkProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            Log.e(TAG, "Program link error: $log")
            GLES20.glDeleteProgram(program)
            throw RuntimeException("GLSL link error: $log")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }
}
