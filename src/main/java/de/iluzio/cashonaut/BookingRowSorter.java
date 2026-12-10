package de.iluzio.cashonaut;

import java.util.Arrays;
import javax.swing.table.TableRowSorter;

/** Keeps the pending group at the top even when filtering or sorting a column in the search table. */
final class BookingRowSorter extends TableRowSorter<EntriesTable> {
    private int[] viewToModel;
    private int[] modelToView;

    @Override public void setModel(EntriesTable model) {
        viewToModel = null;
        modelToView = null;
        super.setModel(model);
    }

    @Override protected void fireRowSorterChanged(int[] previous) {
        var old = viewToModel;
        var model = getModel();
        if (model != null) {
            viewToModel = new int[getViewRowCount()];
            modelToView = new int[model.getRowCount()];
            Arrays.fill(modelToView, -1);
            int next = 0;
            // Stable partition of Swing's filtered and sorted rows.
            for (int group = 0; group < 2; group++) {
                for (int row = 0; row < viewToModel.length; row++) {
                    int index = super.convertRowIndexToModel(row);
                    boolean pending = model.rows.get(index) instanceof Entry e && e.status() == Status.PENDING;
                    if (pending == (group == 0)) {
                        modelToView[index] = next;
                        viewToModel[next++] = index;
                    }
                }
            }
        }
        super.fireRowSorterChanged(old == null ? previous : old);
    }

    @Override public int convertRowIndexToModel(int row) {
        return viewToModel == null ? super.convertRowIndexToModel(row) : viewToModel[row];
    }

    @Override public int convertRowIndexToView(int row) {
        return modelToView == null ? super.convertRowIndexToView(row) : modelToView[row];
    }
}
