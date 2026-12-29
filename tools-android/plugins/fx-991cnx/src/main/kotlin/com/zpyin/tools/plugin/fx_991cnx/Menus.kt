package com.zpyin.tools.plugin.fx_991cnx

/** The menus that every mode shares. */
object Menus {
    private fun Machine.rows(vararg items: Pair<String, () -> Unit>, title: List<String> = emptyList()) = push(MenuScreen.rows(this, items.toList(), title))

    // --- 设置 ----------------------------------------------------------------------------------------------------

    fun settings(m: Machine): MenuScreen {
        val s = m.set
        fun <T> choose(vararg all: Pair<String, T>, title: List<String> = emptyList(), set: (T) -> Unit): () -> Unit =
            { m.rows(*all.map { (t, v) -> t to { set(v); m.closeMenus() } }.toTypedArray(), title = title) }
        fun onOff(q: String, set: (Boolean) -> Unit) = choose("开" to true, "关" to false, title = listOf(q), set = set)
        fun digits(name: String, d: Digits, r: IntRange): Pair<String, () -> Unit> = name to {
            m.push(PickScreen(m, listOf(name), r) { s.digits = d; s.count = if (d == Digits.SCI && it == 0) 10 else it; m.closeMenus() })
        }
        return MenuScreen.rows(m, listOf(
            "输入/输出" to choose(*Io.entries.map { it.label to it }.toTypedArray()) {
                if (it != s.io) {
                    if (it.math != s.io.math) m.memory.functions.clear()
                    s.io = it
                    m.stack.forEach { x -> x.ioChanged() }
                }
            },
            "角度单位" to choose("度(D)" to Angle.DEG, "弧度(R)" to Angle.RAD, "百分度(G)" to Angle.GRA) { s.angle = it },
            "显示格式" to { m.rows(digits("位数(Fix)", Digits.FIX, 0..9), digits("科学(Sci)", Digits.SCI, 0..9), digits("常规(Norm)", Digits.NORM, 1..2)) },
            "工程符号" to onOff("工程符号?") { s.engineering = it },
            "分数结果" to choose("带分数" to true, "假分数" to false) { s.mixed = it },
            "复数" to choose("a+b${Ch.I}" to false, "r∠θ" to true) { s.polar = it },
            "统计" to onOff("频数?") { if (it != s.frequency) { s.frequency = it; m.memory.data.clear(); m.stack.forEach { x -> (x as? StatEditor)?.home() } } },
            "方程/函数" to onOff("复数根?") { s.complexRoots = it },
            "表格" to choose("f(${Ch.X})" to false, "f(${Ch.X}),g(${Ch.X})" to true) { if (it != s.twoFunctions) { s.twoFunctions = it; m.stack.forEach { x -> x.ioChanged() } } },
            "小数点显示" to choose("句点" to false, "逗号" to true) { s.comma = it },
            "数字分隔符" to onOff("数字分隔符?") { s.separator = it },
            "多行 字体" to choose("普通字体" to false, "小字体" to true) { s.smallFont = it },
            "语言" to choose("English" to true, "中文" to false) { s.english = it },
            "对比度" to { m.push(ContrastScreen(m)) },
        ))
    }

    fun reset(m: Machine): MenuScreen {
        fun ask(label: String, f: () -> Unit): Pair<String, () -> Unit> = label to { m.push(AskScreen(m, "清除$label?") { f() }) }
        return MenuScreen.rows(m, listOf(ask("设置数据") { m.resetSettings() }, ask("存储器") { m.resetVariables() }, ask("全部初始化") { m.resetAll() }))
    }

    // --- constants and units --------------------------------------------------------------------------------------

    private fun lists(m: Machine, groups: List<Pair<String, () -> List<Item>>>) = MenuScreen.rows(m, groups.map { (name, f) -> name to { m.push(MenuScreen(m, listOf(Page(f())))) } })

    fun constants(m: Machine) = lists(m, Constants.groups.map { (name, c) -> name to { MenuScreen.small(c.map { it.label to { m.type(it.id) } }, 3) } })
    fun units(m: Machine) = lists(m, Units.groups.map { (name, u) -> name to { MenuScreen.small(u.map { it.label to { m.type(it.id) } }, 2) } })

    // --- OPTN ----------------------------------------------------------------------------------------------------

    private fun hyperbolic(m: Machine) = { m.push(MenuScreen(m, listOf(Page(MenuScreen.grid(
        listOf("sinh", "cosh", "tanh", "sinh⁻¹", "cosh⁻¹", "tanh⁻¹").map { n -> n.replace("⁻¹", Ch.INV) to { m.type("$n(") } }, 2))))) }
    private fun angles(m: Machine) = { m.push(MenuScreen(m, listOf(Page(MenuScreen.grid(listOf("°", "ʳ", "ᵍ").map { it to { m.type(it) } }, 2))))) }
    private fun symbols(m: Machine) = { m.push(MenuScreen(m, listOf(Page(MenuScreen.grid(Ch.ENG.map { "$it" to { m.type("$it") } }, 3))))) }

    /** The page with functions that belong to every mode. */
    fun common(m: Machine): Page = Page(listOf("双曲函数" to hyperbolic(m), "角度单位" to angles(m), "工程符号" to symbols(m)).mapIndexed { i, (t, f) -> Item('1' + i, t, i, action = f) })
}

/** The menu texts of the English setting. */
object English {
    private val words = mapOf(
        "计算" to "Calculate", "复数" to "Complex", "基数" to "Base-N", "矩阵" to "Matrix", "向量" to "Vector", "统计" to "Statistics", "表格" to "Table",
        "方程/函数" to "Equation/Func", "不等式" to "Inequality", "比例" to "Ratio", "选择" to "Select", "是" to "Yes", "取消" to "Cancel", "返回" to "Goto",
        "输入/输出" to "Input/Output", "角度单位" to "Angle Unit", "显示格式" to "Number Format", "工程符号" to "Engineer Symbol", "分数结果" to "Fraction Result",
        "小数点显示" to "Decimal Mark", "数字分隔符" to "Digit Separator", "多行 字体" to "MultiLine Font", "语言" to "Language", "对比度" to "Contrast",
        "数学输入/数学输出" to "MathI/MathO", "数学输入/小数输出" to "MathI/DecimalO", "线性输入/线性输出" to "LineI/LineO", "线性输入/小数输出" to "LineI/DecimalO",
        "度(D)" to "Degree", "弧度(R)" to "Radian", "百分度(G)" to "Gradian", "位数(Fix)" to "Fix", "科学(Sci)" to "Sci", "常规(Norm)" to "Norm",
        "工程符号?" to "Engineer Symbol?", "开" to "On", "关" to "Off", "带分数" to "ab/c", "假分数" to "d/c", "频数?" to "Frequency?", "复数根?" to "Complex Roots?",
        "句点" to "Dot", "逗号" to "Comma", "数字分隔符?" to "Digit Separator?", "普通字体" to "Normal Font", "小字体" to "Small Font", "浅" to "Light", "深" to "Dark",
        "设置数据" to "Setup Data", "存储器" to "Memory", "全部初始化" to "Initialize All", "清除设置数据?" to "Reset OK?", "清除存储器?" to "Clear Memory?", "清除全部初始化?" to "Reset OK?",
        "双曲函数" to "Hyperbolic Func", "辐角" to "Argument", "共轭" to "Conjugate", "实部提取" to "Real Part", "虚部提取" to "Imaginary Part",
        "通用常数" to "Universal", "电磁常数" to "Electromagnetic", "原子与核常数" to "Atomic&Nuclear", "物理化学常数" to "Physico-Chem", "采用值" to "Adopted Values", "其他" to "Other",
        "长度" to "Length", "面积" to "Area", "体积" to "Volume", "质量" to "Mass", "速度" to "Velocity", "压力" to "Pressure", "能量" to "Energy", "功率" to "Power", "温度" to "Temperature",
        "定义矩阵" to "Define Matrix", "编辑矩阵" to "Edit Matrix", "矩阵计算" to "Matrix Calc", "行数?" to "Number of Rows?", "列数?" to "Number of Cols?",
        "行列式" to "Determinant", "转置矩阵" to "Transposition", "单位矩阵" to "Identity", "定义向量" to "Define Vector", "编辑向量" to "Edit Vector", "向量计算" to "Vector Calc",
        "维数?" to "Dimension?", "向量内积" to "Dot Product", "两个向量形成的角" to "Angle", "单位向量" to "Unit Vector",
        "选择类型" to "Select Type", "编辑" to "Editor", "插入行" to "Insert Row", "全部删除" to "Delete All", "单变量计算" to "1-Variable Calc", "双变量计算" to "2-Variable Calc",
        "回归计算" to "Regression Calc", "统计计算" to "Statistics Calc", "数据" to "Data", "求和" to "Summation", "变量" to "Variable", "最小/最大" to "Min/Max", "正态分布" to "Norm Dist", "回归" to "Regression",
        "单变量统计" to "1-Variable", "单变量统计计算" to "1-Variable", "双变量统计计算" to "2-Variable",
        "联立方程" to "Simul Equation", "多项式方程" to "Polynomial", "未知数个数?" to "Num of Unknowns?", "次数?" to "Degree?",
        "无解" to "No Solution", "无穷解" to "Infinite Sol", "无实根" to "No Real Roots", "所有实数" to "All Real Numbers",
        "表格范围" to "Table Range", "开始值" to "Start", "终止值" to "End", "步长" to "Step",
        "语法错误" to "Syntax ERROR", "数学错误" to "Math ERROR", "堆栈错误" to "Stack ERROR", "自变量错" to "Argument ERROR", "维数错误" to "Dimension ERROR", "变量错误" to "Variable ERROR",
        "范围错误" to "Range ERROR", "超时" to "Time Out", "继续" to "Continue",
    )
    fun of(s: String) = words[s] ?: s
}
