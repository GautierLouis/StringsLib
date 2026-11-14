package xyz.louis.kstrings.ide

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import org.jetbrains.kotlin.idea.references.mainReference
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

/**
 * Jumps from a generated string key to its YAML definition, the way the Compose plugin maps
 * `Res.string.hello` to the XML resource.
 *
 * `Strings.hello` resolves to the generated property whose initializer is
 * `StringsResource("hello")`; the YAML key is located in the owning module's
 * `src/resources/strings` directory.
 */
class KstringsGotoDeclarationHandler : GotoDeclarationHandler {

    override fun getGotoDeclarationTargets(
        sourceElement: PsiElement?,
        offset: Int,
        editor: Editor?,
    ): Array<PsiElement>? {
        val element = sourceElement ?: return null
        val property = resolveProperty(element)
        val key = property?.let(::keyOf) ?: literalKey(element) ?: return null
        val module = property?.let { ModuleUtilCore.findModuleForPsiElement(it) }
            ?: ModuleUtilCore.findModuleForPsiElement(element)
            ?: return null

        return findYamlKey(element.project, module, key)?.let { arrayOf(it) }
    }

    private fun resolveProperty(element: PsiElement): KtProperty? {
        val name = element as? KtSimpleNameExpression
            ?: element.parent as? KtSimpleNameExpression
            ?: return null
        return name.mainReference.resolve() as? KtProperty
    }

    private fun keyOf(property: KtProperty): String? {
        val call = property.initializer as? KtCallExpression ?: return null
        return keyOf(call)
    }

    /** Supports clicking the `"hello"` literal inside `StringsResource("hello")` too. */
    private fun literalKey(element: PsiElement): String? {
        val template = element.getParentOfType<KtStringTemplateExpression>(true) ?: return null
        val call = template.getParentOfType<KtCallExpression>(true) ?: return null
        return keyOf(call)
    }

    private fun keyOf(call: KtCallExpression): String? {
        if (call.calleeExpression?.text != STRINGS_RESOURCE) {
            return null
        }
        val literal = (call.valueArguments.firstOrNull()?.getArgumentExpression() as? KtStringTemplateExpression)
            ?.text
            ?: return null
        return literal.removeSurrounding("\"").takeIf { it.isNotEmpty() && '$' !in it }
    }

    private fun findYamlKey(project: Project, module: Module, key: String): PsiElement? {
        val fileIndex = ModuleRootManager.getInstance(module).fileIndex
        val scope = GlobalSearchScope.projectScope(project)
        val files = buildList {
            addAll(FilenameIndex.getAllFilesByExt(project, "yml", scope))
            addAll(FilenameIndex.getAllFilesByExt(project, "yaml", scope))
        }.filter { it.path.contains(STRING_DIRECTORY) && fileIndex.isInContent(it) }

        val pattern = Regex("(?m)^(\\s*)${Regex.escape(key)}\\s*:")
        for (file in files) {
            val psi = PsiManager.getInstance(project).findFile(file) ?: continue
            val match = pattern.find(psi.text) ?: continue
            val offset = match.range.first + match.groupValues[1].length
            return psi.findElementAt(offset) ?: psi
        }
        return null
    }

    private companion object {
        const val STRINGS_RESOURCE = "StringsResource"
        const val STRING_DIRECTORY = "/src/resources/strings/"
    }
}
