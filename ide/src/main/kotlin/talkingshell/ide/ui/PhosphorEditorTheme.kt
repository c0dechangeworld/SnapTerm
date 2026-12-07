package talkingshell.ide.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.colors.ColorKey
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.colors.EditorColorsScheme
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.markup.EffectType
import com.intellij.openapi.editor.markup.TextAttributes
import java.awt.Color

/**
 * 把 IDE 编辑器的配色与字体切换成插件的磷光风格。
 *
 * 改的是**全局** `EditorColorsScheme`（所有项目的编辑器都会变）。
 * 改动前的属性会写进 `PropertiesComponent`，所以 IDE 重启后仍能一键还原。
 */
internal object PhosphorEditorTheme {

    private const val KEY_APPLIED = "talkingshell.editorTheme.applied"
    private const val KEY_FONT_NAME = "talkingshell.editorTheme.fontName"
    private const val KEY_FONT_SIZE = "talkingshell.editorTheme.fontSize"
    private const val KEY_ATTR_PREFIX = "talkingshell.editorTheme.attr."
    private const val KEY_COLOR_PREFIX = "talkingshell.editorTheme.color."

    private const val EDITOR_FONT_SIZE = 13

    private var applied = false

    private val syntaxKeys = listOf(
        HighlighterColors.TEXT,
        DefaultLanguageHighlighterColors.KEYWORD,
        DefaultLanguageHighlighterColors.STRING,
        DefaultLanguageHighlighterColors.NUMBER,
        DefaultLanguageHighlighterColors.LINE_COMMENT,
        DefaultLanguageHighlighterColors.BLOCK_COMMENT,
        DefaultLanguageHighlighterColors.DOC_COMMENT,
        DefaultLanguageHighlighterColors.IDENTIFIER,
        DefaultLanguageHighlighterColors.OPERATION_SIGN,
        DefaultLanguageHighlighterColors.BRACKETS,
        DefaultLanguageHighlighterColors.SEMICOLON,
        DefaultLanguageHighlighterColors.DOT,
        DefaultLanguageHighlighterColors.COMMA,
    )

    private val plainColorKeys = listOf(
        EditorColors.CARET_COLOR,
        EditorColors.CARET_ROW_COLOR,
        EditorColors.SELECTION_BACKGROUND_COLOR,
        EditorColors.LINE_NUMBERS_COLOR,
        EditorColors.INDENT_GUIDE_COLOR,
    )

    private val monospaceCandidates = listOf(
        "JetBrains Mono",
        "Menlo",
        "SF Mono",
        "Consolas",
        "DejaVu Sans Mono",
    )

    /** 懒获取：PropertiesComponent 是平台服务，不能在类初始化阶段访问。 */
    private val store: PropertiesComponent? by lazy {
        ApplicationManager.getApplication()?.let { PropertiesComponent.getInstance() }
    }

    fun isApplied(): Boolean = applied || (store?.getBoolean(KEY_APPLIED, false) == true)

    fun apply() {
        if (isApplied()) return

        val scheme = EditorColorsManager.getInstance().globalScheme
        val style = currentStyle()
        val primary = style.primary.toAwt()
        val accent = style.accent.toAwt()
        val muted = style.muted.toAwt()
        val background = style.background.toAwt()
        val surface = style.surface.toAwt()

        backup(scheme)

        scheme.setAttributes(
            HighlighterColors.TEXT,
            TextAttributes().apply {
                foregroundColor = primary
                backgroundColor = background
            }
        )
        scheme.setAttributes(DefaultLanguageHighlighterColors.KEYWORD, patch(scheme, DefaultLanguageHighlighterColors.KEYWORD, accent, bold = true))
        scheme.setAttributes(DefaultLanguageHighlighterColors.STRING, patch(scheme, DefaultLanguageHighlighterColors.STRING, warm))
        scheme.setAttributes(DefaultLanguageHighlighterColors.NUMBER, patch(scheme, DefaultLanguageHighlighterColors.NUMBER, cool))
        scheme.setAttributes(DefaultLanguageHighlighterColors.LINE_COMMENT, patch(scheme, DefaultLanguageHighlighterColors.LINE_COMMENT, muted, italic = true))
        scheme.setAttributes(DefaultLanguageHighlighterColors.BLOCK_COMMENT, patch(scheme, DefaultLanguageHighlighterColors.BLOCK_COMMENT, muted, italic = true))
        scheme.setAttributes(DefaultLanguageHighlighterColors.DOC_COMMENT, patch(scheme, DefaultLanguageHighlighterColors.DOC_COMMENT, muted, italic = true))
        scheme.setAttributes(DefaultLanguageHighlighterColors.IDENTIFIER, patch(scheme, DefaultLanguageHighlighterColors.IDENTIFIER, primary))
        scheme.setAttributes(DefaultLanguageHighlighterColors.OPERATION_SIGN, patch(scheme, DefaultLanguageHighlighterColors.OPERATION_SIGN, accent))
        scheme.setAttributes(DefaultLanguageHighlighterColors.BRACKETS, patch(scheme, DefaultLanguageHighlighterColors.BRACKETS, primary))
        scheme.setAttributes(DefaultLanguageHighlighterColors.SEMICOLON, patch(scheme, DefaultLanguageHighlighterColors.SEMICOLON, primary))
        scheme.setAttributes(DefaultLanguageHighlighterColors.DOT, patch(scheme, DefaultLanguageHighlighterColors.DOT, primary))
        scheme.setAttributes(DefaultLanguageHighlighterColors.COMMA, patch(scheme, DefaultLanguageHighlighterColors.COMMA, primary))

        scheme.setColor(EditorColors.CARET_COLOR, accent)
        scheme.setColor(EditorColors.CARET_ROW_COLOR, withAlpha(primary, 0.06f))
        scheme.setColor(EditorColors.SELECTION_BACKGROUND_COLOR, withAlpha(accent, 0.28f))
        scheme.setColor(EditorColors.LINE_NUMBERS_COLOR, muted)
        scheme.setColor(EditorColors.INDENT_GUIDE_COLOR, surface)

        runCatching {
            scheme.setEditorFontName(pickMonospaceFont())
            scheme.setEditorFontSize(EDITOR_FONT_SIZE)
        }

        EditorColorsManager.getInstance().setGlobalScheme(scheme)
        store?.setValue(KEY_APPLIED, true)
        applied = true
    }

    fun restore() {
        if (!isApplied()) return

        val scheme = EditorColorsManager.getInstance().globalScheme
        val saved = store

        syntaxKeys.forEach { key ->
            decode(saved?.getValue(KEY_ATTR_PREFIX + key.externalName))?.let { scheme.setAttributes(key, it) }
        }
        plainColorKeys.forEach { key ->
            val raw = saved?.getValue(KEY_COLOR_PREFIX + key.externalName)
            if (!raw.isNullOrBlank()) {
                raw.toIntOrNull()?.let { scheme.setColor(key, Color(it)) }
            }
        }
        saved?.getValue(KEY_FONT_NAME)?.let { scheme.setEditorFontName(it) }
        saved?.getValue(KEY_FONT_SIZE)?.toIntOrNull()?.let { scheme.setEditorFontSize(it) }

        EditorColorsManager.getInstance().setGlobalScheme(scheme)

        clearBackup()
        applied = false
    }

    private fun backup(scheme: EditorColorsScheme) {
        val saved = store ?: return
        syntaxKeys.forEach { key ->
            saved.setValue(KEY_ATTR_PREFIX + key.externalName, encode(scheme.getAttributes(key)))
        }
        plainColorKeys.forEach { key ->
            saved.setValue(KEY_COLOR_PREFIX + key.externalName, scheme.getColor(key)?.rgb?.toString() ?: "")
        }
        saved.setValue(KEY_FONT_NAME, scheme.getEditorFontName())
        saved.setValue(KEY_FONT_SIZE, scheme.getEditorFontSize().toString())
    }

    private fun clearBackup() {
        val saved = store ?: return
        syntaxKeys.forEach { saved.unsetValue(KEY_ATTR_PREFIX + it.externalName) }
        plainColorKeys.forEach { saved.unsetValue(KEY_COLOR_PREFIX + it.externalName) }
        saved.unsetValue(KEY_FONT_NAME)
        saved.unsetValue(KEY_FONT_SIZE)
        saved.unsetValue(KEY_APPLIED)
    }

    /** `fg;bg;effect;fontType;effectType`，颜色用 rgb，缺省为 -1。 */
    private fun encode(attributes: TextAttributes?): String {
        if (attributes == null) return ""
        return listOf(
            attributes.foregroundColor?.rgb ?: -1,
            attributes.backgroundColor?.rgb ?: -1,
            attributes.effectColor?.rgb ?: -1,
            attributes.fontType,
            attributes.effectType?.name ?: "-",
        ).joinToString(";")
    }

    private fun decode(raw: String?): TextAttributes? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(";")
        if (parts.size < 5) return null

        val effectType = parts[4].takeIf { it != "-" }
            ?.let { runCatching { EffectType.valueOf(it) }.getOrNull() }

        return TextAttributes(
            colorOf(parts[0].toIntOrNull() ?: -1),
            colorOf(parts[1].toIntOrNull() ?: -1),
            colorOf(parts[2].toIntOrNull() ?: -1),
            effectType,
            parts[3].toIntOrNull() ?: 0,
        )
    }

    private fun patch(
        scheme: EditorColorsScheme,
        key: TextAttributesKey,
        foreground: Color,
        bold: Boolean = false,
        italic: Boolean = false,
    ): TextAttributes {
        val attributes = scheme.getAttributes(key)?.clone() ?: TextAttributes()
        attributes.foregroundColor = foreground
        attributes.backgroundColor = null
        if (bold) attributes.fontType = attributes.fontType or java.awt.Font.BOLD
        if (italic) attributes.fontType = attributes.fontType or java.awt.Font.ITALIC
        return attributes
    }

    private fun colorOf(rgb: Int): Color? = if (rgb < 0) null else Color(rgb)

    private fun withAlpha(color: Color, alpha: Float): Color =
        Color(color.red, color.green, color.blue, (alpha * 255).toInt().coerceIn(0, 255))

    /** 优先用 IDE 常见的等宽字体，都没有就退回系统等宽。 */
    private fun pickMonospaceFont(): String {
        val installed = runCatching {
            java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                .availableFontFamilyNames
                .toSet()
        }.getOrDefault(emptySet())

        return monospaceCandidates.firstOrNull { it in installed } ?: "Monospaced"
    }

    /** 磷光配色里的辅助色：暖色用于字符串，冷色用于数字。 */
    private val warm: Color = Color(0xE0, 0xC0, 0x80)
    private val cool: Color = Color(0x80, 0xD0, 0xD0)
}
