package com.example.anjiannotes.ui.math

/**
 * 数学公式的抽象语法树（AST）。
 *
 * 解析层（[MathLatexParser]）只负责把 LaTeX 子集解析成结构；行内公式由
 * [MathLinearizer] 线性化为 Unicode 文本，独立公式（`$$…$$`、`\[…\]`、```math 围栏）
 * 由 [MathLayoutEngine] 按 TeX 盒模型排版。
 *
 * 参考：KaTeX「Function Support」符号 / 环境清单、TeX 的数学轴（math axis）与
 * 显示样式 / 文本样式 / 上下标样式的比例约定。全部离线实现，不引入网络或第三方库。
 */
internal sealed interface MathNode

/** 横向顺序排列（子节点共享同一基线）。 */
internal data class MathRow(val children: List<MathNode>) : MathNode

/** 原子种类：决定正体 / 斜体、运算符间距与线性化时的留白。 */
internal enum class MathAtomKind {
    ORDINARY,
    VARIABLE,
    NUMBER,
    FUNCTION,
    BINARY,
    RELATION,
    OPEN,
    CLOSE,
    PUNCT,
    TEXT
}

/** 字体变体：DEFAULT 按原子种类自动选择，其余对应 \mathrm / \mathbf / \mathbb 等命令。 */
internal enum class MathFontStyle {
    DEFAULT,
    ROMAN,
    BOLD,
    ITALIC,
    BLACKBOARD,
    SCRIPT,
    MONO
}

/** 大型运算符的上下限位置：无、上下堆叠（\sum）、右侧（\int）。 */
internal enum class MathLimits { NONE, ABOVE_BELOW, SIDE }

internal data class MathAtom(
    val text: String,
    val kind: MathAtomKind = MathAtomKind.ORDINARY,
    val fontStyle: MathFontStyle = MathFontStyle.DEFAULT,
    val limits: MathLimits = MathLimits.NONE
) : MathNode

/** 水平空白，单位 em（相对当前字号）。负值在排版时按 0 处理。 */
internal data class MathSpace(val em: Float) : MathNode

/** 分式；[hasBar] 为 false 时用于 \binom 的二项式系数。 */
internal data class MathFraction(
    val numerator: MathNode,
    val denominator: MathNode,
    val hasBar: Boolean = true
) : MathNode

/** 根式；[index] 为 null 表示平方根。 */
internal data class MathSqrt(val index: MathNode?, val body: MathNode) : MathNode

/** 上下标；[base] 可以是任意节点（空行表示只有上下标的缺省底数）。 */
internal data class MathScripts(
    val base: MathNode,
    val superscript: MathNode? = null,
    val subscript: MathNode? = null
) : MathNode

/** 自适应定界符：\left … \right、\binom 与矩阵外壳共用。null 表示该侧无定界符（`.`）。 */
internal data class MathDelimited(val open: String?, val close: String?, val body: MathNode) : MathNode

internal enum class MathColumnAlign { CENTER, LEFT, RIGHT }

/** 矩阵 / 分段函数 / 对齐环境：按行、列组织的节点网格。 */
internal data class MathMatrix(
    val rows: List<List<MathNode>>,
    val left: String? = null,
    val right: String? = null,
    val columnAlign: MathColumnAlign = MathColumnAlign.CENTER
) : MathNode

/** 上下堆叠：\sum_{}^{}、\lim_{}、\overset / \underset / \stackrel 与 \overbrace 等。 */
internal data class MathUnderOver(
    val base: MathNode,
    val above: MathNode? = null,
    val below: MathNode? = null
) : MathNode

internal enum class MathAccentKind {
    HAT, WIDE_HAT, BAR, OVERLINE, UNDERLINE, VEC, TILDE, WIDE_TILDE,
    DOT, DDOT, CHECK, BREVE, ACUTE, GRAVE,
    OVER_RIGHT_ARROW, OVER_LEFT_ARROW, UNDER_RIGHT_ARROW, UNDER_LEFT_ARROW
}

/** 重音与上下划线：\hat、\vec、\overline、\underline 等。 */
internal data class MathAccent(val kind: MathAccentKind, val body: MathNode) : MathNode

/** 把子节点列表合并为单节点：空列表 → 空行，单子节点 → 子节点自身。 */
internal fun mathRowOf(children: List<MathNode>): MathNode {
    val meaningful = children.filterNot { it is MathRow && it.children.isEmpty() }
    return when (meaningful.size) {
        0 -> MathRow(emptyList())
        1 -> meaningful[0]
        else -> MathRow(meaningful)
    }
}

internal fun MathNode.isEmptyMath(): Boolean = this is MathRow && children.isEmpty()

/** 节点最左侧原子种类（用于运算符间距与函数名后的细空判断）。 */
internal fun mathLeadingAtomKind(node: MathNode): MathAtomKind? = when (node) {
    is MathAtom -> node.kind
    is MathRow -> node.children.asSequence().filterNot { it is MathSpace }.mapNotNull { mathLeadingAtomKind(it) }.firstOrNull()
    is MathScripts -> mathLeadingAtomKind(node.base)
    is MathAccent -> mathLeadingAtomKind(node.body)
    is MathUnderOver -> mathLeadingAtomKind(node.base)
    is MathDelimited -> if (node.open != null) MathAtomKind.OPEN else mathLeadingAtomKind(node.body)
    is MathFraction, is MathSqrt, is MathMatrix, is MathSpace -> null
}

/** 节点最右侧原子种类。 */
internal fun mathTrailingAtomKind(node: MathNode): MathAtomKind? = when (node) {
    is MathAtom -> node.kind
    is MathRow -> node.children.asReversed().asSequence().filterNot { it is MathSpace }.mapNotNull { mathTrailingAtomKind(it) }.firstOrNull()
    is MathScripts -> mathTrailingAtomKind(node.base)
    is MathAccent -> mathTrailingAtomKind(node.body)
    is MathUnderOver -> mathTrailingAtomKind(node.base)
    is MathDelimited -> if (node.close != null) MathAtomKind.CLOSE else mathTrailingAtomKind(node.body)
    is MathFraction, is MathSqrt, is MathMatrix, is MathSpace -> null
}

/**
 * 该节点之后是否需要一个「函数名 → 参数」式的细空：命名函数（\sin x）、
 * 带上下限的大型运算符（\sum_{i=1}^{n} i、\lim_{x\to0} f(x)）都需要与右侧操作数分开。
 */
internal fun mathNeedsFollowingGap(node: MathNode?): Boolean = when (node) {
    null -> false
    is MathAtom -> node.kind == MathAtomKind.FUNCTION || node.limits != MathLimits.NONE
    is MathScripts -> mathNeedsFollowingGap(node.base)
    is MathUnderOver -> node.above != null || node.below != null
    is MathAccent -> mathNeedsFollowingGap(node.body)
    else -> false
}

/**
 * TeX 数学间距（单位 em）的简化版：二元运算符两侧各 0.22em、关系符两侧各 0.28em、
 * 标点右侧 0.17em、函数名与参数之间 0.17em（紧跟左括号时不留空）。
 * 数值取自 TeX 的 thickmuskip / medmuskip / thinmuskip 量级。
 */
internal object MathSpacing {
    fun spacingLeft(kind: MathAtomKind?): Float = when (kind) {
        MathAtomKind.BINARY -> 0.22f
        MathAtomKind.RELATION -> 0.28f
        else -> 0f
    }

    fun spacingRight(kind: MathAtomKind?): Float = when (kind) {
        MathAtomKind.BINARY -> 0.22f
        MathAtomKind.RELATION -> 0.28f
        MathAtomKind.PUNCT -> 0.17f
        else -> 0f
    }

    const val FUNCTION_GAP_EM: Float = 0.17f
}
