package top.bogey.touch_tool.ui.blueprint;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 网格缓冲的回归测试：曾因容量按 max(行, 列) 计算，细线档一旦超过该数量就 putGridLine 越界。
 */
public class BlueprintGridTest {

    // 容量必须能装下「全部行线 + 全部列线」落在同一档的极端情况
    @Test
    public void capacityHoldsAllLinesInOneBucket() {
        int[][] cases = {{0, 0}, {1, 1}, {1, 500}, {500, 1}, {97, 97}, {2, 3}};
        for (int[] item : cases) {
            int rows = item[0];
            int cols = item[1];
            int capacity = BlueprintGrid.capacity(rows, cols);
            assertTrue("capacity " + capacity + " < lines " + (rows + cols),
                    capacity >= (rows + cols) * 4);
        }
    }

    // 模拟 97 行 + 97 列全部落进细线档：逐条写入不应越过容量
    @Test
    public void thinBucketFitsEveryLine() {
        int rows = 97;
        int cols = 97;
        int capacity = BlueprintGrid.capacity(rows, cols);
        int offset = 0;
        for (int i = 0; i < rows + cols; i++) {
            offset += 4;
            assertTrue("越界于第 " + (i + 1) + " 条线", offset <= capacity);
        }
        assertEquals((rows + cols) * 4, offset);
    }

    @Test
    public void bucketClassifiesOriginAndDecade() {
        assertEquals(BlueprintGrid.BUCKET_CENTER, BlueprintGrid.bucket(0));
        assertEquals(BlueprintGrid.BUCKET_BIG, BlueprintGrid.bucket(10));
        assertEquals(BlueprintGrid.BUCKET_BIG, BlueprintGrid.bucket(-10));
        assertEquals(BlueprintGrid.BUCKET_BIG, BlueprintGrid.bucket(100));
        assertEquals(BlueprintGrid.BUCKET_THIN, BlueprintGrid.bucket(1));
        assertEquals(BlueprintGrid.BUCKET_THIN, BlueprintGrid.bucket(-1));
        assertEquals(BlueprintGrid.BUCKET_THIN, BlueprintGrid.bucket(9));
        assertEquals(BlueprintGrid.BUCKET_THIN, BlueprintGrid.bucket(11));
    }
}
