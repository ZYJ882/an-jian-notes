package com.example.anjiannotes.ui.math

/**
 * LaTeX 数学符号表。
 *
 * 覆盖范围参照 KaTeX 的「Function Support」分组：希腊字母、二元运算符、关系符、箭头、
 * 大型运算符、命名函数、定界符与常用普通符号；字母类命令（\mathbb、\mathcal）在
 * 这里转换成 Unicode 数学字母，排版时按正体渲染。未收录的命令由解析器降级为命令名的
 * 正体文本，保证公式里不出现原始反斜杠。
 */
internal object MathSymbols {

    private val table: Map<String, MathNode> = buildMap {
        // —— 希腊字母（小写按变量斜体，大写按普通正体）——
        put("alpha", variable("α")); put("beta", variable("β")); put("gamma", variable("γ"))
        put("delta", variable("δ")); put("epsilon", variable("ϵ")); put("varepsilon", variable("ε"))
        put("zeta", variable("ζ")); put("eta", variable("η")); put("theta", variable("θ"))
        put("vartheta", variable("ϑ")); put("iota", variable("ι")); put("kappa", variable("κ"))
        put("varkappa", variable("ϰ")); put("lambda", variable("λ")); put("mu", variable("μ"))
        put("nu", variable("ν")); put("xi", variable("ξ")); put("omicron", variable("ο"))
        put("pi", variable("π")); put("varpi", variable("ϖ")); put("rho", variable("ρ"))
        put("varrho", variable("ϱ")); put("sigma", variable("σ")); put("varsigma", variable("ς"))
        put("tau", variable("τ")); put("upsilon", variable("υ")); put("phi", variable("ϕ"))
        put("varphi", variable("φ")); put("chi", variable("χ")); put("psi", variable("ψ"))
        put("omega", variable("ω")); put("digamma", variable("ϝ"))
        put("Gamma", ordinary("Γ")); put("Delta", ordinary("Δ")); put("Theta", ordinary("Θ"))
        put("Lambda", ordinary("Λ")); put("Xi", ordinary("Ξ")); put("Pi", ordinary("Π"))
        put("Sigma", ordinary("Σ")); put("Upsilon", ordinary("Υ")); put("Phi", ordinary("Φ"))
        put("Psi", ordinary("Ψ")); put("Omega", ordinary("Ω"))
        put("varGamma", ordinary("Γ")); put("varDelta", ordinary("Δ")); put("varTheta", ordinary("Θ"))
        put("varLambda", ordinary("Λ")); put("varXi", ordinary("Ξ")); put("varPi", ordinary("Π"))
        put("varSigma", ordinary("Σ")); put("varUpsilon", ordinary("Υ")); put("varPhi", ordinary("Φ"))
        put("varPsi", ordinary("Ψ")); put("varOmega", ordinary("Ω"))

        // —— 其它字母类符号 ——
        put("imath", variable("ı")); put("jmath", variable("ȷ")); put("ell", variable("ℓ"))
        put("hbar", ordinary("ℏ")); put("hslash", ordinary("ℏ")); put("wp", ordinary("℘"))
        put("Re", ordinary("ℜ")); put("Im", ordinary("ℑ")); put("aleph", ordinary("ℵ"))
        put("beth", ordinary("ℶ")); put("gimel", ordinary("ℷ")); put("daleth", ordinary("ℸ"))
        put("eth", ordinary("ð")); put("partial", ordinary("∂")); put("nabla", ordinary("∇"))
        put("Bbbk", ordinary("𝕜")); put("Finv", ordinary("Ⅎ")); put("Game", ordinary("⅁"))

        // —— 二元运算符 ——
        put("pm", binary("±")); put("mp", binary("∓")); put("times", binary("×")); put("div", binary("÷"))
        put("cdot", binary("·")); put("cdotp", binary("·")); put("ast", binary("∗")); put("star", binary("⋆"))
        put("circ", binary("∘")); put("bullet", binary("∙")); put("oplus", binary("⊕")); put("ominus", binary("⊖"))
        put("otimes", binary("⊗")); put("oslash", binary("⊘")); put("odot", binary("⊙")); put("cup", binary("∪"))
        put("cap", binary("∩")); put("sqcup", binary("⊔")); put("sqcap", binary("⊓")); put("vee", binary("∨"))
        put("wedge", binary("∧")); put("land", binary("∧")); put("lor", binary("∨")); put("setminus", binary("∖"))
        put("smallsetminus", binary("∖")); put("wr", binary("≀")); put("diamond", binary("⋄"))
        put("triangleleft", binary("◁")); put("triangleright", binary("▷")); put("bigtriangleup", binary("△"))
        put("bigtriangledown", binary("▽")); put("amalg", binary("⨿")); put("uplus", binary("⊎"))
        put("boxplus", binary("⊞")); put("boxminus", binary("⊟")); put("boxtimes", binary("⊠")); put("boxdot", binary("⊡"))
        put("ltimes", binary("⋉")); put("rtimes", binary("⋊")); put("leftthreetimes", binary("⋋")); put("rightthreetimes", binary("⋌"))
        put("curlyvee", binary("⋎")); put("curlywedge", binary("⋏")); put("circledast", binary("⊛")); put("circledcirc", binary("⊚"))
        put("circleddash", binary("⊝")); put("dotplus", binary("∔")); put("divideontimes", binary("⋇")); put("intercal", binary("⊺"))
        put("barwedge", binary("⊼")); put("veebar", binary("⊻")); put("doublebarwedge", binary("⩞")); put("Cap", binary("⋒"))
        put("Cup", binary("⋓")); put("And", binary("&")); put("bmod", binary("mod", MathFontStyle.ROMAN))
        put("mod", binary("mod", MathFontStyle.ROMAN)); put("pmod", binary("mod", MathFontStyle.ROMAN))

        // —— 关系符 ——
        put("leq", relation("≤")); put("le", relation("≤")); put("geq", relation("≥")); put("ge", relation("≥"))
        put("neq", relation("≠")); put("ne", relation("≠")); put("equiv", relation("≡")); put("sim", relation("∼"))
        put("simeq", relation("≃")); put("approx", relation("≈")); put("cong", relation("≅")); put("propto", relation("∝"))
        put("subset", relation("⊂")); put("supset", relation("⊃")); put("subseteq", relation("⊆")); put("supseteq", relation("⊇"))
        put("subsetneq", relation("⊊")); put("supsetneq", relation("⊋")); put("in", relation("∈")); put("notin", relation("∉"))
        put("ni", relation("∋")); put("owns", relation("∋")); put("notni", relation("∌")); put("mid", relation("∣"))
        put("parallel", relation("∥")); put("nparallel", relation("∦")); put("perp", relation("⊥")); put("ll", relation("≪"))
        put("gg", relation("≫")); put("prec", relation("≺")); put("succ", relation("≻")); put("preceq", relation("⪯"))
        put("succeq", relation("⪰")); put("asymp", relation("≍")); put("doteq", relation("≐")); put("models", relation("⊨"))
        put("vdash", relation("⊢")); put("dashv", relation("⊣")); put("smile", relation("⌣")); put("frown", relation("⌢"))
        put("triangleq", relation("≜")); put("coloneqq", relation("≔")); put("eqqcolon", relation("≕")); put("lesssim", relation("≲"))
        put("gtrsim", relation("≳")); put("lessapprox", relation("⪅")); put("gtrapprox", relation("⪆")); put("leqslant", relation("⩽"))
        put("geqslant", relation("⩾")); put("nleq", relation("≰")); put("ngeq", relation("≱")); put("nless", relation("≮"))
        put("ngtr", relation("≯")); put("nsim", relation("≁")); put("ncong", relation("≇")); put("nmid", relation("∤"))
        put("nvdash", relation("⊬")); put("nvDash", relation("⊭")); put("bowtie", relation("⋈")); put("Join", relation("⋈"))
        put("pitchfork", relation("⋔")); put("therefore", relation("∴")); put("because", relation("∵"))
        put("lessgtr", relation("≶")); put("gtrless", relation("≷")); put("eqcirc", relation("≖")); put("circeq", relation("≗"))
        put("vartriangleleft", relation("⊲")); put("vartriangleright", relation("⊳")); put("trianglelefteq", relation("⊴"))
        put("trianglerighteq", relation("⊵")); put("multimap", relation("⊸")); put("shortmid", relation("∣"))
        put("shortparallel", relation("∥")); put("Subset", relation("⋐")); put("Supset", relation("⋑")); put("sqsubset", relation("⊏"))
        put("sqsupset", relation("⊐")); put("sqsubseteq", relation("⊑")); put("sqsupseteq", relation("⊒")); put("vDash", relation("⊨"))
        put("Vdash", relation("⊩")); put("Vvdash", relation("⊪")); put("nsubseteq", relation("⊈")); put("nsupseteq", relation("⊉"))
        put("nleftarrow", relation("↚")); put("nrightarrow", relation("↛")); put("nLeftarrow", relation("⇍")); put("nRightarrow", relation("⇏"))
        put("nleftrightarrow", relation("↮")); put("nLeftrightarrow", relation("⇎"))

        // —— 箭头 ——
        put("to", relation("→")); put("rightarrow", relation("→")); put("leftarrow", relation("←")); put("gets", relation("←"))
        put("leftrightarrow", relation("↔")); put("Rightarrow", relation("⇒")); put("Leftarrow", relation("⇐"))
        put("Leftrightarrow", relation("⇔")); put("implies", relation("⟹")); put("impliedby", relation("⟸")); put("iff", relation("⟺"))
        put("mapsto", relation("↦")); put("longmapsto", relation("⟼")); put("uparrow", relation("↑")); put("downarrow", relation("↓"))
        put("updownarrow", relation("↕")); put("Uparrow", relation("⇑")); put("Downarrow", relation("⇓")); put("Updownarrow", relation("⇕"))
        put("longrightarrow", relation("⟶")); put("longleftarrow", relation("⟵")); put("Longrightarrow", relation("⟹"))
        put("Longleftarrow", relation("⟸")); put("longleftrightarrow", relation("⟷")); put("Longleftrightarrow", relation("⟺"))
        put("nearrow", relation("↗")); put("searrow", relation("↘")); put("swarrow", relation("↙")); put("nwarrow", relation("↖"))
        put("hookrightarrow", relation("↪")); put("hookleftarrow", relation("↩")); put("twoheadrightarrow", relation("↠"))
        put("twoheadleftarrow", relation("↞")); put("rightarrowtail", relation("↣")); put("leftarrowtail", relation("↢"))
        put("leftharpoonup", relation("↼")); put("rightharpoonup", relation("⇀")); put("leftharpoondown", relation("↽"))
        put("rightharpoondown", relation("⇁")); put("rightleftharpoons", relation("⇌")); put("leftrightharpoons", relation("⇋"))
        put("rightrightarrows", relation("⇉")); put("leftleftarrows", relation("⇇")); put("rightleftarrows", relation("⇄"))
        put("leftrightarrows", relation("⇆")); put("upuparrows", relation("⇈")); put("downdownarrows", relation("⇊"))
        put("curvearrowleft", relation("↶")); put("curvearrowright", relation("↷")); put("circlearrowleft", relation("↺"))
        put("circlearrowright", relation("↻")); put("rightsquigarrow", relation("⇝")); put("leadsto", relation("⇝"))
        put("dashrightarrow", relation("⇢")); put("dashleftarrow", relation("⇠")); put("Lsh", relation("↰")); put("Rsh", relation("↱"))
        put("looparrowleft", relation("↫")); put("looparrowright", relation("↬")); put("leftrightsquigarrow", relation("↭"))

        // —— 普通符号 ——
        put("infty", ordinary("∞")); put("forall", ordinary("∀")); put("exists", ordinary("∃")); put("nexists", ordinary("∄"))
        put("emptyset", ordinary("∅")); put("varnothing", ordinary("∅")); put("angle", ordinary("∠")); put("measuredangle", ordinary("∡"))
        put("sphericalangle", ordinary("∢")); put("triangle", ordinary("△")); put("square", ordinary("□")); put("Box", ordinary("□"))
        put("blacksquare", ordinary("■")); put("blacktriangle", ordinary("▲")); put("blacktriangledown", ordinary("▼"))
        put("blacktriangleleft", ordinary("◀")); put("blacktriangleright", ordinary("▶")); put("triangledown", ordinary("▽"))
        put("lozenge", ordinary("◊")); put("blacklozenge", ordinary("◆")); put("Diamond", ordinary("◇")); put("cdots", ordinary("⋯"))
        put("ldots", ordinary("…")); put("dots", ordinary("…")); put("mathellipsis", ordinary("…")); put("vdots", ordinary("⋮"))
        put("ddots", ordinary("⋱")); put("prime", ordinary("′")); put("backprime", ordinary("‵")); put("top", ordinary("⊤"))
        put("bot", ordinary("⊥")); put("neg", ordinary("¬")); put("lnot", ordinary("¬")); put("surd", ordinary("√"))
        put("flat", ordinary("♭")); put("natural", ordinary("♮")); put("sharp", ordinary("♯")); put("clubsuit", ordinary("♣"))
        put("diamondsuit", ordinary("♢")); put("heartsuit", ordinary("♡")); put("spadesuit", ordinary("♠")); put("checkmark", ordinary("✓"))
        put("dag", ordinary("†")); put("dagger", ordinary("†")); put("ddag", ordinary("‡")); put("ddagger", ordinary("‡"))
        put("S", ordinary("§")); put("P", ordinary("¶")); put("pounds", ordinary("£")); put("yen", ordinary("¥"))
        put("euro", ordinary("€")); put("degree", ordinary("°")); put("backslash", ordinary("∖")); put("mho", ordinary("℧"))
        put("complement", ordinary("∁")); put("maltese", ordinary("⚥")); put("bigstar", ordinary("★"))
        put("diagdown", ordinary("╲")); put("diagup", ordinary("╱")); put("textbar", ordinary("|")); put("textbardbl", ordinary("‖"))
        put("KaTeX", ordinary("KaTeX")); put("LaTeX", ordinary("LaTeX")); put("TeX", ordinary("TeX"))
        put("copyright", ordinary("©")); put("circledR", ordinary("®")); put("circledS", ordinary("Ⓢ"))
        put("pounds", ordinary("£")); put("textsterling", ordinary("£")); put("textdollar", ordinary("$"))

        // —— 括号 / 定界符（未配合 \left \right 时的普通写法）——
        put("lbrace", open("{")); put("rbrace", close("}")); put("lbrack", open("[")); put("rbrack", close("]"))
        put("langle", open("⟨")); put("rangle", close("⟩")); put("lfloor", open("⌊")); put("rfloor", close("⌋"))
        put("lceil", open("⌈")); put("rceil", close("⌉")); put("vert", ordinary("|")); put("lvert", open("|"))
        put("rvert", close("|")); put("Vert", ordinary("‖")); put("lVert", open("‖")); put("rVert", close("‖"))
        put("lgroup", open("⟮")); put("rgroup", close("⟯")); put("lmoustache", open("⎰")); put("rmoustache", close("⎱"))
        put("ulcorner", open("⌜")); put("urcorner", close("⌝")); put("llcorner", open("⌞")); put("lrcorner", close("⌟"))

        // —— 大型运算符 ——
        put("sum", operator("∑", MathLimits.ABOVE_BELOW)); put("prod", operator("∏", MathLimits.ABOVE_BELOW))
        put("coprod", operator("∐", MathLimits.ABOVE_BELOW)); put("int", operator("∫", MathLimits.SIDE))
        put("iint", operator("∬", MathLimits.SIDE)); put("iiint", operator("∭", MathLimits.SIDE)); put("iiiint", operator("⨌", MathLimits.SIDE))
        put("oint", operator("∮", MathLimits.SIDE)); put("intop", operator("∫", MathLimits.SIDE)); put("smallint", operator("∫", MathLimits.SIDE))
        put("bigcup", operator("⋃", MathLimits.ABOVE_BELOW)); put("bigcap", operator("⋂", MathLimits.ABOVE_BELOW))
        put("bigsqcup", operator("⨆", MathLimits.ABOVE_BELOW)); put("bigvee", operator("⋁", MathLimits.ABOVE_BELOW))
        put("bigwedge", operator("⋀", MathLimits.ABOVE_BELOW)); put("bigoplus", operator("⨁", MathLimits.ABOVE_BELOW))
        put("bigotimes", operator("⨂", MathLimits.ABOVE_BELOW)); put("bigodot", operator("⨀", MathLimits.ABOVE_BELOW))
        put("biguplus", operator("⨄", MathLimits.ABOVE_BELOW))

        // —— 命名函数（正体；部分在独立公式中把上下限放在正上 / 正下）——
        put("sin", function("sin")); put("cos", function("cos")); put("tan", function("tan")); put("cot", function("cot"))
        put("sec", function("sec")); put("csc", function("csc")); put("cosec", function("cosec"))
        put("arcsin", function("arcsin")); put("arccos", function("arccos")); put("arctan", function("arctan"))
        put("sinh", function("sinh")); put("cosh", function("cosh")); put("tanh", function("tanh")); put("coth", function("coth"))
        put("log", function("log")); put("ln", function("ln")); put("lg", function("lg")); put("exp", function("exp"))
        put("lim", function("lim", MathLimits.ABOVE_BELOW)); put("limsup", function("lim sup", MathLimits.ABOVE_BELOW))
        put("liminf", function("lim inf", MathLimits.ABOVE_BELOW)); put("max", function("max", MathLimits.ABOVE_BELOW))
        put("min", function("min", MathLimits.ABOVE_BELOW)); put("sup", function("sup", MathLimits.ABOVE_BELOW))
        put("inf", function("inf", MathLimits.ABOVE_BELOW)); put("det", function("det", MathLimits.ABOVE_BELOW))
        put("dim", function("dim")); put("ker", function("ker")); put("deg", function("deg")); put("gcd", function("gcd"))
        put("arg", function("arg")); put("Pr", function("Pr", MathLimits.ABOVE_BELOW)); put("hom", function("hom"))
        put("tg", function("tg")); put("ctg", function("ctg")); put("sh", function("sh")); put("ch", function("ch"))
        put("th", function("th")); put("cth", function("cth")); put("arctg", function("arctg")); put("arcctg", function("arcctg"))
        put("cotg", function("cotg"))
    }

    /** \left / \right / \big 等命令后的定界符名 → 实际字符。 */
    private val delimiters: Map<String, String> = mapOf(
        "lbrace" to "{", "rbrace" to "}", "lbrack" to "[", "rbrack" to "]", "backslash" to "∖",
        "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉",
        "vert" to "|", "lvert" to "|", "rvert" to "|", "Vert" to "‖", "lVert" to "‖", "rVert" to "‖",
        "lgroup" to "⟮", "rgroup" to "⟯", "lmoustache" to "⎰", "rmoustache" to "⎱",
        "uparrow" to "↑", "downarrow" to "↓", "updownarrow" to "↕",
        "Uparrow" to "⇑", "Downarrow" to "⇓", "Updownarrow" to "⇕"
    )

    /** \not 后的取反映射；未收录的组合原样返回。 */
    private val negated: Map<String, String> = mapOf(
        "=" to "≠", "∈" to "∉", "∋" to "∌", "⊂" to "⊄", "⊃" to "⊅", "⊆" to "⊈", "⊇" to "⊉",
        "→" to "↛", "←" to "↚", "≡" to "≢", "∼" to "≁", "≈" to "≉", "≤" to "≰", "≥" to "≱",
        "|" to "∤", "∥" to "∦", "<" to "≮", ">" to "≯", "≃" to "≄", "≅" to "≇", "⇒" to "⇏", "⇐" to "⇍",
        "↔" to "↮", "⇔" to "⇎", "⊢" to "⊬", "⊨" to "⊭", "≺" to "⊀", "≻" to "⊁", "≼" to "⋠", "≽" to "⋡"
    )

    fun lookup(name: String): MathNode? = table[name]

    fun lookupDelimiter(name: String): String? = delimiters[name]

    fun negatedText(text: String): String? = negated[text]

    fun isKnownCommand(name: String): Boolean = table.containsKey(name) || delimiters.containsKey(name)

    // —— 字体变体 ——

    /**
     * 把字体命令作用到子树上。只有字母 / 数字会做 Unicode 数学字母替换；
     * \mathrm、\mathbf 等只改字形属性，\mathbb、\mathcal 额外映射成双线体 / 花体字符。
     */
    fun applyFontStyle(node: MathNode, style: MathFontStyle): MathNode = when (node) {
        is MathAtom -> node.copy(
            text = when (style) {
                MathFontStyle.BLACKBOARD -> mapCodePoints(node.text, ::blackboardCodePoint)
                MathFontStyle.SCRIPT -> mapCodePoints(node.text, ::scriptCodePoint)
                else -> node.text
            },
            fontStyle = style
        )
        is MathRow -> node.copy(children = node.children.map { applyFontStyle(it, style) })
        is MathScripts -> node.copy(
            base = applyFontStyle(node.base, style),
            superscript = node.superscript?.let { applyFontStyle(it, style) },
            subscript = node.subscript?.let { applyFontStyle(it, style) }
        )
        is MathFraction -> node.copy(
            numerator = applyFontStyle(node.numerator, style),
            denominator = applyFontStyle(node.denominator, style)
        )
        is MathSqrt -> node.copy(index = node.index?.let { applyFontStyle(it, style) }, body = applyFontStyle(node.body, style))
        is MathDelimited -> node.copy(body = applyFontStyle(node.body, style))
        is MathMatrix -> node.copy(rows = node.rows.map { row -> row.map { applyFontStyle(it, style) } })
        is MathUnderOver -> node.copy(
            base = applyFontStyle(node.base, style),
            above = node.above?.let { applyFontStyle(it, style) },
            below = node.below?.let { applyFontStyle(it, style) }
        )
        is MathAccent -> node.copy(body = applyFontStyle(node.body, style))
        is MathSpace -> node
    }

    private fun mapCodePoints(text: String, mapper: (Int) -> Int): String {
        if (text.isEmpty()) return text
        val builder = StringBuilder(text.length * 2)
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            builder.appendCodePoint(mapper(codePoint))
            index += Character.charCount(codePoint)
        }
        return builder.toString()
    }

    // Unicode 数学字母表里大写字母与部分小写字母并不连续（ℂ、ℋ、ℯ 等留在 Letterlike Symbols 区），
    // 因此按码点逐个列出；小写 / 数字用连续区间的偏移计算。
    private val BlackboardUpper = intArrayOf(
        0x1D538, 0x1D539, 0x2102, 0x1D53B, 0x1D53C, 0x1D53D, 0x1D53E, 0x210D, 0x1D540, 0x1D541,
        0x1D542, 0x1D543, 0x1D544, 0x2115, 0x1D546, 0x2119, 0x211A, 0x211D, 0x1D54A, 0x1D54B,
        0x1D54C, 0x1D54D, 0x1D54E, 0x1D54F, 0x1D550, 0x2124
    )
    private val ScriptUpper = intArrayOf(
        0x1D49C, 0x212C, 0x1D49E, 0x1D49F, 0x2130, 0x2131, 0x1D4A2, 0x210B, 0x2110, 0x1D4A5,
        0x1D4A6, 0x2112, 0x2133, 0x1D4A9, 0x1D4AA, 0x1D4AB, 0x1D4AC, 0x211B, 0x1D4AE, 0x1D4AF,
        0x1D4B0, 0x1D4B1, 0x1D4B2, 0x1D4B3, 0x1D4B4, 0x1D4B5
    )
    private val ScriptLower = intArrayOf(
        0x1D4B6, 0x1D4B7, 0x1D4B8, 0x1D4B9, 0x212F, 0x1D4BB, 0x210A, 0x1D4BD, 0x1D4BE, 0x1D4BF,
        0x1D4C0, 0x1D4C1, 0x1D4C2, 0x1D4C3, 0x2134, 0x1D4C5, 0x1D4C6, 0x1D4C7, 0x1D4C8, 0x1D4C9,
        0x1D4CA, 0x1D4CB, 0x1D4CC, 0x1D4CD, 0x1D4CE, 0x1D4CF
    )

    private fun blackboardCodePoint(codePoint: Int): Int = when (codePoint) {
        in 'A'.code..'Z'.code -> BlackboardUpper[codePoint - 'A'.code]
        in 'a'.code..'z'.code -> 0x1D552 + (codePoint - 'a'.code)
        in '0'.code..'9'.code -> 0x1D7D8 + (codePoint - '0'.code)
        else -> codePoint
    }

    private fun scriptCodePoint(codePoint: Int): Int = when (codePoint) {
        in 'A'.code..'Z'.code -> ScriptUpper[codePoint - 'A'.code]
        in 'a'.code..'z'.code -> ScriptLower[codePoint - 'a'.code]
        else -> codePoint
    }

    // —— 构造辅助 ——
    private fun ordinary(text: String) = MathAtom(text, MathAtomKind.ORDINARY, MathFontStyle.ROMAN)
    private fun variable(text: String) = MathAtom(text, MathAtomKind.VARIABLE)
    private fun binary(text: String, style: MathFontStyle = MathFontStyle.DEFAULT) = MathAtom(text, MathAtomKind.BINARY, style)
    private fun relation(text: String) = MathAtom(text, MathAtomKind.RELATION, MathFontStyle.ROMAN)
    private fun open(text: String) = MathAtom(text.trim(), MathAtomKind.OPEN, MathFontStyle.ROMAN)
    private fun close(text: String) = MathAtom(text, MathAtomKind.CLOSE, MathFontStyle.ROMAN)
    private fun operator(text: String, limits: MathLimits) = MathAtom(text, MathAtomKind.ORDINARY, MathFontStyle.ROMAN, limits)
    private fun function(text: String, limits: MathLimits = MathLimits.NONE) =
        MathAtom(text, MathAtomKind.FUNCTION, MathFontStyle.ROMAN, limits)
}
