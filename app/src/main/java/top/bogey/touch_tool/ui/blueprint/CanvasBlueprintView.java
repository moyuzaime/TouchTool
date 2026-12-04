package top.bogey.touch_tool.ui.blueprint;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;

import com.google.android.material.button.MaterialButton;

import java.util.List;

import top.bogey.touch_tool.MainApplication;
import top.bogey.touch_tool.R;
import top.bogey.touch_tool.bean.action.Action;
import top.bogey.touch_tool.bean.action.start.ManualStartAction;
import top.bogey.touch_tool.bean.action.start.StartAction;
import top.bogey.touch_tool.bean.save.task.TaskSaver;
import top.bogey.touch_tool.bean.task.Task;
import top.bogey.touch_tool.service.MainAccessibilityService;
import top.bogey.touch_tool.ui.blueprint.canvas.BlueprintCanvasView;
import top.bogey.touch_tool.ui.blueprint.selecter.select_action.SelectActionDialog;

/**
 * Canvas 版蓝图页：加载任务后交给 {@link BlueprintCanvasView} 自绘。
 * 值编辑、任务代码等仍跳经典编辑器（{@link BlueprintView}）。
 */
public class CanvasBlueprintView extends Fragment implements BlueprintCanvasView.UiListener {
    private BlueprintCanvasView canvas;
    private TextView titleView;
    private MaterialButton undoButton;
    private MaterialButton redoButton;
    private Task task;
    private String taskId;
    private long lastRunClick;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.view_canvas_blueprint, container, false);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            view.setPadding(0, bars.top, 0, 0);
            return insets;
        });
        canvas = root.findViewById(R.id.canvas);
        titleView = root.findViewById(R.id.titleView);
        MaterialButton backButton = root.findViewById(R.id.backButton);
        MaterialButton runButton = root.findViewById(R.id.runButton);
        MaterialButton moreButton = root.findViewById(R.id.moreButton);
        undoButton = root.findViewById(R.id.undoButton);
        redoButton = root.findViewById(R.id.redoButton);
        MaterialButton addButton = root.findViewById(R.id.addButton);

        canvas.setUiListener(this);
        canvas.setHistoryListener(this::refreshHistoryButtons);
        backButton.setOnClickListener(v -> popBack());
        runButton.setOnClickListener(v -> runTask());
        moreButton.setOnClickListener(v -> showMoreMenu());
        undoButton.setOnClickListener(v -> {
            canvas.undo();
            refreshHistoryButtons();
        });
        redoButton.setOnClickListener(v -> {
            canvas.redo();
            refreshHistoryButtons();
        });
        addButton.setOnClickListener(v -> {
            if (task == null) return;
            // 选择器本身不自动收起，这里保留引用，选完一张就关掉
            SelectActionDialog[] holder = new SelectActionDialog[1];
            holder[0] = new SelectActionDialog(requireContext(), task, action -> {
                if (action != null) canvas.addActionAtViewCenter(action);
                if (holder[0] != null) holder[0].dismiss();
            });
            holder[0].show();
        });
        refreshHistoryButtons();

        CanvasBlueprintViewArgs args = CanvasBlueprintViewArgs.fromBundle(requireArguments());
        taskId = args.getTaskId();
        TaskSaver.getInstance().loadAsync(taskId, loaded -> {
            if (loaded == null || canvas == null) return;
            task = loaded;
            TaskSaver.getInstance().pin(task.getId());
            titleView.setText(task.getTitle());
            canvas.setTask(task);
        });
        return root;
    }

    private void popBack() {
        NavController controller = NavHostFragment.findNavController(this);
        controller.popBackStack();
    }

    private void refreshHistoryButtons() {
        if (undoButton == null || redoButton == null) return;
        undoButton.setEnabled(canvas != null && canvas.canUndo());
        redoButton.setEnabled(canvas != null && canvas.canRedo());
    }

    @Override
    public void onClassicEdit() {
        if (taskId == null) return;
        NavHostFragment.findNavController(this)
                .navigate(CanvasBlueprintViewDirections.actionCanvasToBlueprint(taskId));
    }

    @Override
    public void onRunTask() {
        runTask();
    }

    private void runTask() {
        long now = System.currentTimeMillis();
        if (now - lastRunClick < 300) return;
        lastRunClick = now;
        MainAccessibilityService service = MainApplication.getInstance().getService();
        if (service == null || !service.isEnabled()) {
            Toast.makeText(requireContext(), R.string.blueprint_run_hint, Toast.LENGTH_SHORT).show();
            return;
        }
        Task current = task;
        if (current == null) return;
        for (Action action : current.getActions()) {
            if (action instanceof ManualStartAction manual) {
                service.runTask(current, manual);
                return;
            }
        }
        List<Action> startActions = current.getActions(StartAction.class);
        int hint = startActions.isEmpty() ? R.string.blueprint_run_no_manual : R.string.blueprint_run_trigger_only;
        Toast.makeText(requireContext(), hint, Toast.LENGTH_SHORT).show();
    }

    private void showMoreMenu() {
        String[] items = {"保存", "任务代码", "经典编辑器", "重置视图"};
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        if (task != null) task.save();
                    } else if (which == 1) {
                        if (task != null) {
                            top.bogey.touch_tool.ui.blueprint.code.TaskCodeDialog.show(requireContext(), task, () -> {
                                canvas.clearHistory();
                                canvas.refresh();
                            });
                        }
                    } else if (which == 2) {
                        onClassicEdit();
                    } else if (which == 3) {
                        canvas.setScaleValue(0.75f);
                    }
                })
                .show();
    }

    @Override
    public void onPause() {
        super.onPause();
        if (task != null) task.save();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (taskId != null) TaskSaver.getInstance().unpin(taskId);
        canvas = null;
    }
}
