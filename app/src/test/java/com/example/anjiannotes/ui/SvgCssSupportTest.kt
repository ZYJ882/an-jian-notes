package com.example.anjiannotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AndroidSVG CSS 兼容预处理契约（v2.26.1）：
 * 修复「带 `:root { --变量 }` / `var()` / `@media (prefers-color-scheme)` 的 SVG 在 AndroidSVG 1.4
 * 里整张图变成纯黑」的问题——预处理后不应残留 var()、--变量声明、不支持的 @media / 伪类。
 */
class SvgCssSupportTest {

    private fun prepare(svg: String, dark: Boolean = false): String = SvgCssSupport.prepareSvg(svg, dark)

    @Test
    fun rootVariables_areResolvedIntoClassRules() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 50">
            <style>
            :root { --bg:#f8fafc; --panel:#ffffff; --border:#e2e8f0; --teal:#0d9488; --text:#1e293b; }
            .panel { fill: var(--panel); stroke: var(--border); }
            .c-teal { fill: var(--teal); }
            .node-text { fill: var(--text); }
            </style>
            <rect class="panel" width="100" height="50"/>
            </svg>
        """.trimIndent()

        val out = prepare(svg)

        assertFalse(out.contains("var("))
        assertFalse(out.contains("--bg"))
        assertFalse(out.contains(":root"))
        assertTrue(out, out.contains(".panel{fill:#ffffff;stroke:#e2e8f0}"))
        assertTrue(out, out.contains(".c-teal{fill:#0d9488}"))
        assertTrue(out, out.contains(".node-text{fill:#1e293b}"))
    }

    @Test
    fun darkMediaQuery_followsThemeFlag() {
        val svg = """
            <svg><style>
            :root { --bg:#ffffff; --fg:#111111; }
            @media (prefers-color-scheme: dark) { :root { --bg:#0b1220; --fg:#e5e7eb; } }
            .box { fill: var(--bg); }
            </style><rect class="box"/></svg>
        """.trimIndent()

        val light = prepare(svg, dark = false)
        assertTrue(light, light.contains(".box{fill:#ffffff}"))
        assertFalse(light, light.contains("#0b1220"))
        assertFalse(light, light.contains("@media"))

        val dark = prepare(svg, dark = true)
        assertTrue(dark, dark.contains(".box{fill:#0b1220}"))
        assertFalse(dark, dark.contains("#ffffff"))
        assertFalse(dark, dark.contains("@media"))
    }

    @Test
    fun unresolvedVariable_usesThemeNeutralFallbackInsteadOfBlack() {
        val svg = "<svg><style>.box{fill:var(--missing);stroke:var(--nope, #ff0000)}</style><rect class=\"box\"/></svg>"

        val light = prepare(svg, dark = false)
        assertFalse(light.contains("var("))
        assertTrue(light, light.contains("fill:#334155"))
        assertTrue(light, light.contains("stroke:#ff0000"))

        val dark = prepare(svg, dark = true)
        assertTrue(dark, dark.contains("fill:#E2E8F0"))
    }

    @Test
    fun nestedVariablesAndForwardReferences_areResolved() {
        val svg = """
            <svg><style>
            .box { fill: var(--a); }
            :root { --b: #00ff00; --a: var(--b); --c: var(--a, #0000ff); }
            .other { stroke: var(--c); }
            </style></svg>
        """.trimIndent()

        val out = prepare(svg)

        assertFalse(out.contains("var("))
        assertTrue(out, out.contains(".box{fill:#00ff00}"))
        assertTrue(out, out.contains(".other{stroke:#00ff00}"))
    }

    @Test
    fun inlineStyleCustomProperties_areResolvedAndStripped() {
        val svg = "<svg style=\"--c:#123456\"><rect style=\"fill:var(--c);stroke:rgb(1,2,3)\"/></svg>"

        val out = prepare(svg)

        assertFalse(out.contains("var("))
        assertFalse(out, out.contains("--c"))
        assertTrue(out, out.contains("style=\"fill:#123456;stroke:rgb(1,2,3)\""))
    }

    @Test
    fun unsupportedPseudoClassRules_areDroppedWithoutLosingOthers() {
        val svg = """
            <svg><style>
            .ok { fill: #00aa00; }
            .bad:is(.a, .b) { fill: #ff0000; }
            .after { fill: #0000ff; }
            .pseudo::before { content: "x"; }
            .hover:hover { fill: #abcdef; }
            </style></svg>
        """.trimIndent()

        val out = prepare(svg)

        assertFalse(out, out.contains(":is("))
        assertFalse(out, out.contains("::before"))
        assertTrue(out, out.contains(".ok{fill:#00aa00}"))
        assertTrue(out, out.contains(".after{fill:#0000ff}"))
        // :hover 在 AndroidSVG 里是受支持但永不匹配的伪类，保留不会破坏解析
        assertTrue(out, out.contains(".hover:hover{fill:#abcdef}"))
    }

    @Test
    fun otherAtRules_areDroppedAndScreenMediaIsUnwrapped() {
        val svg = """
            <svg><style>
            @charset "UTF-8";
            @import url("other.css");
            @supports (display: grid) { .grid { fill: #00ff00; } }
            @keyframes spin { from { opacity: 0; } to { opacity: 1; } }
            @media print { .print { fill: #000000; } }
            @media screen and (max-width: 600px) { .narrow { fill: #111111; } }
            .keep { fill: #123456; }
            </style></svg>
        """.trimIndent()

        val out = prepare(svg)

        assertFalse(out, out.contains(".grid"))
        assertFalse(out, out.contains("spin"))
        assertFalse(out, out.contains(".print"))
        assertFalse(out, out.contains("@"))
        assertTrue(out, out.contains(".narrow{fill:#111111}"))
        assertTrue(out, out.contains(".keep{fill:#123456}"))
    }

    @Test
    fun commentsCdataAndImportant_areNormalized() {
        val svg = "<svg><style><![CDATA[/* 注释 */ .a { fill: #abcdef !important; } ]]></style><rect class=\"a\"/></svg>"

        val out = prepare(svg)

        assertTrue(out, out.contains(".a{fill:#abcdef}"))
        assertFalse(out, out.contains("CDATA"))
        assertFalse(out, out.contains("!important"))
    }

    @Test
    fun diagramLikeStylesheet_allClassesReceiveResolvedColors() {
        // 复刻用户截图里那类 AI 生成的图示 SVG：:root 变量 + prefers-color-scheme + 多个 class
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 700 300">
            <style>
            :root{--bg:#f8fafc;--panel:#ffffff;--border:#e2e8f0;--text:#1e293b;--muted:#64748b;
                  --teal:#0d9488;--purple:#7c3aed;--amber:#d97706;--green:#16a34a}
            @media (prefers-color-scheme: dark){
              :root{--bg:#0f172a;--panel:#1e293b;--border:#334155;--text:#e2e8f0;--muted:#94a3b8}
            }
            .panel{fill:var(--panel);stroke:var(--border);stroke-width:1}
            .node-bg{stroke:#ffffff;stroke-width:1}
            .c-teal{fill:var(--teal)}
            .c-purple{fill:var(--purple)}
            .c-amber{fill:var(--amber)}
            .c-green{fill:var(--green)}
            .node-text{fill:#ffffff;font-size:11px}
            .muted{fill:var(--muted)}
            </style>
            <rect class="panel" x="8" y="8" width="340" height="270" rx="12"/>
            <rect class="node-bg c-teal" x="46" y="138" width="68" height="22" rx="6"/>
            <rect class="node-bg c-purple" x="230" y="138" width="68" height="22" rx="6"/>
            <text class="node-text" x="80" y="153" text-anchor="middle">希尔薇</text>
            <text class="muted" x="508" y="60" text-anchor="middle">大爆炸起就是</text>
            </svg>
        """.trimIndent()

        val light = prepare(svg, dark = false)
        assertFalse(light.contains("var("))
        assertFalse(light.contains("--"))
        assertFalse(light.contains("@media"))
        assertTrue(light, light.contains(".panel{fill:#ffffff;stroke:#e2e8f0;stroke-width:1}"))
        assertTrue(light, light.contains(".c-teal{fill:#0d9488}"))
        assertTrue(light, light.contains(".c-purple{fill:#7c3aed}"))
        assertTrue(light, light.contains(".muted{fill:#64748b}"))

        val dark = prepare(svg, dark = true)
        assertTrue(dark, dark.contains(".panel{fill:#1e293b;stroke:#334155;stroke-width:1}"))
        assertTrue(dark, dark.contains(".muted{fill:#94a3b8}"))
        // 颜色变量没在 dark 分支里改写，仍然沿用亮色的定义
        assertTrue(dark, dark.contains(".c-teal{fill:#0d9488}"))
    }

    @Test
    fun svgWithoutStyleOrVariables_isReturnedUnchanged() {
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><rect fill=\"#ff0000\" width=\"4\" height=\"4\"/></svg>"
        assertEquals(svg, prepare(svg))
        assertEquals(svg, prepare(svg, dark = true))
    }

    @Test
    fun modernColorFunctions_areNormalizedOrFallenBack() {
        val svg = """
            <svg><style>
            .a { fill: rgb(255 0 0 / 50%); }
            .b { stroke: hsl(210 40% 98%); }
            .c { fill: oklch(0.7 0.1 180); }
            .d { fill: color-mix(in srgb, red 50%, blue); }
            .e { fill: none; }
            .f { stroke: url(#grad); }
            .g { color: #abc; }
            .h { fill: #12345678; }
            .i { stop-color: rebeccapurple; }
            </style></svg>
        """.trimIndent()

        val out = prepare(svg, dark = false)

        assertTrue(out, out.contains(".a{fill:rgba(255,0,0,0.5)}"))
        assertTrue(out, out.contains(".b{stroke:hsl(210,40%,98%)}"))
        assertTrue(out, out.contains(".c{fill:#334155}"))
        assertTrue(out, out.contains(".d{fill:#334155}"))
        assertTrue(out, out.contains(".e{fill:none}"))
        assertTrue(out, out.contains(".f{stroke:url(#grad)}"))
        assertTrue(out, out.contains(".g{color:#abc}"))
        assertTrue(out, out.contains(".h{fill:#12345678}"))
        assertTrue(out, out.contains(".i{stop-color:rebeccapurple}"))
    }

    @Test
    fun presentationAttributes_normalizeColorsWithoutTouchingOtherAttributes() {
        val svg = "<svg><rect fill=\"rgb(10 20 30 / 50%)\" stroke=\"oklch(0.8 0.1 100)\" " +
            "color=\"#fff\" stop-color=\"url(#g)\" fill-opacity=\"0.5\" width=\"10\" height=\"10\"/></svg>"

        val out = prepare(svg, dark = false)

        assertTrue(out, out.contains("fill=\"rgba(10,20,30,0.5)\""))
        assertTrue(out, out.contains("stroke=\"#334155\""))
        assertTrue(out, out.contains("color=\"#fff\""))
        assertTrue(out, out.contains("stop-color=\"url(#g)\""))
        assertTrue(out, out.contains("fill-opacity=\"0.5\""))

        val dark = prepare(svg, dark = true)
        assertTrue(dark, dark.contains("stroke=\"#E2E8F0\""))
    }

    @Test
    fun inlineStyleColorValues_areNormalized() {
        val svg = "<svg><rect style=\"fill: oklch(0.7 0.1 180); stroke: rgb(1 2 3 / 50%)\" width=\"4\" height=\"4\"/></svg>"

        val out = prepare(svg, dark = false)

        assertTrue(out, out.contains("style=\"fill:#334155;stroke:rgba(1,2,3,0.5)\""))
    }
}
