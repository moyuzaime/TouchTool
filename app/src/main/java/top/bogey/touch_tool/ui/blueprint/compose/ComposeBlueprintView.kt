package top.bogey.touch_tool.ui.blueprint.compose

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavOptions
import androidx.navigation.fragment.findNavController
import top.bogey.touch_tool.R
import top.bogey.touch_tool.ui.blueprint.compose.theme.BlueprintTheme

/**
 * Compose 蓝图画布入口（方案 §4.3）：与经典 BlueprintView 并存，任务菜单实验入口进入。
 */
class ComposeBlueprintView : Fragment() {

    private var viewModel: BlueprintViewModel? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val vm = ViewModelProvider(this)[BlueprintViewModel::class.java]
        viewModel = vm
        val taskId = arguments?.getString("taskId").orEmpty()
        if (taskId.isNotEmpty()) vm.load(taskId)

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                BlueprintTheme {
                    BlueprintScreen(
                        viewModel = vm,
                        onBack = { goBack() },
                        onClassicEditor = { goClassic() },
                    )
                }
            }
        }
    }

    // 从任务列表直接进入时「经典编辑器」需落到经典蓝图；从经典页进来则退回原页
    private fun goClassic() {
        if (!isAdded) return
        viewModel?.controller?.save()
        val controller = findNavController()
        if (controller.previousBackStackEntry?.destination?.id == R.id.blueprint) {
            controller.popBackStack()
            return
        }
        val args = Bundle().apply { putString("taskId", arguments?.getString("taskId").orEmpty()) }
        controller.navigate(
            R.id.action_compose_to_blueprint,
            args,
            NavOptions.Builder().setPopUpTo(R.id.composeBlueprint, true).build(),
        )
    }

    private fun goBack() {
        if (!isAdded) return
        viewModel?.controller?.save()
        findNavController().popBackStack()
    }

    override fun onDestroyView() {
        viewModel?.controller?.save()
        super.onDestroyView()
    }
}
