package shogun.task;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProgressTooltipTest {
    @Test
    void keepsEachActiveTaskAndResetsWhenAllTasksFinish() {
        ProgressTooltip tooltip = new ProgressTooltip();
        Object firstTask = new Object();
        Object secondTask = new Object();

        assertEquals("Shogun", tooltip.getToolTip());

        tooltip.update(firstTask, "java > 21 (installing, Waiting for start...)");
        tooltip.update(secondTask, "Background task");
        tooltip.update(firstTask, "java > 21 (installing, 10%)");

        assertEquals("Shogun\njava > 21 (installing, 10%)\nBackground task", tooltip.getToolTip());

        tooltip.remove(secondTask);
        assertEquals("Shogun\njava > 21 (installing, 10%)", tooltip.getToolTip());

        tooltip.remove(firstTask);
        assertEquals("Shogun", tooltip.getToolTip());
    }

    @Test
    void retainsDuplicateLabelsAsSeparateTasks() {
        ProgressTooltip tooltip = new ProgressTooltip();
        Object firstTask = new Object();
        Object secondTask = new Object();

        tooltip.update(firstTask, "Refreshing java");
        tooltip.update(secondTask, "Refreshing java");
        tooltip.remove(firstTask);

        assertEquals("Shogun\nRefreshing java", tooltip.getToolTip());
    }
}