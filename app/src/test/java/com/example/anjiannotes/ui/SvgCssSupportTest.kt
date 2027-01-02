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
        assertTrue(light, light.contains("fill:#64748b"))
        assertTrue(light, light.contains("stroke:#ff0000"))

        val dark = prepare(svg, dark = true)
        assertTrue(dark, dark.contains("fill:#94a3b8"))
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
        assertTrue(out, out.contains(".c{fill:#64748b}"))
        assertTrue(out, out.contains(".d{fill:#64748b}"))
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
        assertTrue(out, out.contains("stroke=\"#64748b\""))
        assertTrue(out, out.contains("color=\"#fff\""))
        assertTrue(out, out.contains("stop-color=\"url(#g)\""))
        assertTrue(out, out.contains("fill-opacity=\"0.5\""))

        val dark = prepare(svg, dark = true)
        assertTrue(dark, dark.contains("stroke=\"#94a3b8\""))
    }

    @Test
    fun inlineStyleColorValues_areNormalized() {
        val svg = "<svg><rect style=\"fill: oklch(0.7 0.1 180); stroke: rgb(1 2 3 / 50%)\" width=\"4\" height=\"4\"/></svg>"

        val out = prepare(svg, dark = false)

        assertTrue(out, out.contains("style=\"fill:#64748b;stroke:rgba(1,2,3,0.5)\""))
    }

    // —— 用户反馈的「现在是蓝的了」：SVG 只引用宿主网页主题变量 / 颜色类，自身不带任何定义 ——

    private val hostThemeDiagramSvg = """
<svg viewBox="0 0 680 430" xmlns="http://www.w3.org/2000/svg" font-family="sans-serif">
  <style>
    text { fill: var(--foreground); }
    .muted { fill: var(--muted-foreground); }
    .panel { fill: var(--card); stroke: var(--border); rx: 12; }
    .node-bg { fill: var(--node-bg); stroke: var(--node-border); }
    .node-text { fill: var(--node-text); font-size: 12px; }
  </style>

  <rect class="panel" x="16" y="16" width="312" height="250" rx="12"/>
  <text x="172" y="42" text-anchor="middle" font-size="14" font-weight="bold">① 分支时间线（选择产生）</text>
  <text x="172" y="60" text-anchor="middle" class="muted" font-size="11">由不同选择分裂 → 彼此高度相似</text>

  <line x1="172" y1="90" x2="172" y2="200" stroke="var(--viz-series-1)" stroke-width="3"/>
  <line x1="172" y1="110" x2="80" y2="150" stroke="var(--viz-series-2)" stroke-width="2"/>
  <line x1="172" y1="130" x2="264" y2="150" stroke="var(--viz-series-3)" stroke-width="2"/>
  <line x1="172" y1="160" x2="110" y2="210" stroke="var(--viz-series-4)" stroke-width="2"/>
  <line x1="172" y1="180" x2="240" y2="210" stroke="var(--viz-series-5)" stroke-width="2"/>

  <rect class="node-bg c-blue" x="132" y="84" width="80" height="22" rx="6"/>
  <text class="node-text" x="172" y="99" text-anchor="middle">616 主线</text>
  <rect class="node-bg c-teal" x="46" y="138" width="68" height="22" rx="6"/>
  <text class="node-text" x="80" y="153" text-anchor="middle">希尔薇</text>
  <rect class="node-bg c-purple" x="230" y="138" width="68" height="22" rx="6"/>
  <text class="node-text" x="264" y="153" text-anchor="middle">老年洛基</text>
  <rect class="node-bg c-amber" x="76" y="198" width="68" height="22" rx="6"/>
  <text class="node-text" x="110" y="213" text-anchor="middle">时间劫案</text>
  <rect class="node-bg c-green" x="206" y="198" width="68" height="22" rx="6"/>
  <text class="node-text" x="240" y="213" text-anchor="middle">其他分支</text>

  <circle cx="424" cy="130" r="34" class="node-bg c-pink"/>
  <circle cx="600" cy="190" r="26" class="node-bg c-gray"/>
</svg>
""".trimIndent()

    @Test
    fun hostThemeOnlyDiagram_lightTheme_getsSemanticColorsAndColorClasses() {
        val out = prepare(hostThemeDiagramSvg, dark = false)

        assertFalse(out, out.contains("var("))
        assertFalse(out, out.contains("--"))
        // 变量按语义解析：正文深色字、面板白底灰边、节点白字
        assertTrue(out, out.contains("text{fill:#0f172a}"))
        assertTrue(out, out.contains(".muted{fill:#64748b}"))
        assertTrue(out, out.contains(".panel{fill:#ffffff;stroke:#e2e8f0;rx:12}"))
        assertTrue(out, out.contains(".node-bg{fill:#ffffff;stroke:#e2e8f0}"))
        assertTrue(out, out.contains(".node-text{fill:#ffffff;font-size:12px}"))
        // 连线系列色
        assertTrue(out, out.contains("stroke=\"#2563eb\""))
        assertTrue(out, out.contains("stroke=\"#0d9488\""))
        assertTrue(out, out.contains("stroke=\"#7c3aed\""))
        assertTrue(out, out.contains("stroke=\"#d97706\""))
        assertTrue(out, out.contains("stroke=\"#16a34a\""))
        // 未定义的颜色类补齐为默认调色板，并追加在样式表末尾（可覆盖 .node-bg 的 fill）
        val lastNodeText = out.indexOf(".node-text{fill:#ffffff;font-size:12px}")
        for (expected in listOf(
            ".c-blue{fill:#3b82f6}", ".c-teal{fill:#14b8a6}", ".c-purple{fill:#a855f7}",
            ".c-amber{fill:#f59e0b}", ".c-green{fill:#22c55e}", ".c-pink{fill:#ec4899}",
            ".c-gray{fill:#6b7280}"
        )) {
            val index = out.indexOf(expected)
            assertTrue("缺少 $expected", index > lastNodeText)
        }
        // 没有引用到的颜色类不会凭空生成
        assertFalse(out, out.contains(".c-red{"))
    }

    @Test
    fun hostThemeOnlyDiagram_darkTheme_getsDarkSemanticColors() {
        val out = prepare(hostThemeDiagramSvg, dark = true)

        assertTrue(out, out.contains("text{fill:#e2e8f0}"))
        assertTrue(out, out.contains(".muted{fill:#94a3b8}"))
        assertTrue(out, out.contains(".panel{fill:#1e293b;stroke:#334155;rx:12}"))
        assertTrue(out, out.contains(".node-bg{fill:#1e293b;stroke:#334155}"))
        assertTrue(out, out.contains(".node-text{fill:#ffffff;font-size:12px}"))
        // 节点颜色类与连线系列色不随主题变化
        assertTrue(out, out.contains(".c-teal{fill:#14b8a6}"))
        assertTrue(out, out.contains("stroke=\"#2563eb\""))
    }

    @Test
    fun hostThemeVariablesInAttributes_getSemanticDefaults() {
        val svg = "<svg><rect fill=\"var(--card)\" stroke=\"var(--border)\"/>" +
            "<text fill=\"var(--foreground)\">x</text><line stroke=\"var(--viz-series-3)\"/></svg>"

        val light = prepare(svg, dark = false)
        assertTrue(light, light.contains("fill=\"#ffffff\""))
        assertTrue(light, light.contains("stroke=\"#e2e8f0\""))
        assertTrue(light, light.contains("fill=\"#0f172a\""))
        assertTrue(light, light.contains("stroke=\"#7c3aed\""))

        val dark = prepare(svg, dark = true)
        assertTrue(dark, dark.contains("fill=\"#1e293b\""))
        assertTrue(dark, dark.contains("stroke=\"#334155\""))
        assertTrue(dark, dark.contains("fill=\"#e2e8f0\""))
        assertTrue(dark, dark.contains("stroke=\"#7c3aed\""))
    }

    @Test
    fun colorClassesWithoutAnyStyleBlock_getGeneratedStyleElement() {
        val svg = "<svg><rect class=\"c-blue\" width=\"4\" height=\"4\"/><circle class=\"node-red\"/></svg>"

        val out = prepare(svg, dark = false)

        assertTrue(out, out.contains("<style>.c-blue{fill:#3b82f6}.node-red{fill:#ef4444}</style>"))
    }
}
