package tw.tib.financisto.blotter;

import android.database.Cursor;
import android.database.CursorWrapper;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import tw.tib.financisto.db.DatabaseHelper.BlotterColumns;
import tw.tib.financisto.model.Category;

/**
 * Replaces the account running balance of a blotter cursor with a running balance accumulated
 * from the rows of the cursor itself, from the oldest to the newest one.
 *
 * Rows may belong to different accounts, so the balance is accumulated per currency.
 */
public class QueriedRunningBalanceCursor extends CursorWrapper {

    private static final int FROM_BALANCE = BlotterColumns.from_account_balance.ordinal();
    private static final int TO_BALANCE = BlotterColumns.to_account_balance.ordinal();

    private final long[] fromBalances;
    private final long[] toBalances;

    /**
     * Reads the whole cursor, so it should be created in a background thread.
     *
     * @param oldestFirst       true if the cursor is sorted from older to newer transactions
     * @param transfersMirrored true if each side of a transfer has its own row
     *                          (v_blotter_for_account_with_splits), false if a transfer is
     *                          a single row holding both sides (v_all_transactions)
     */
    public QueriedRunningBalanceCursor(Cursor cursor, boolean oldestFirst, boolean transfersMirrored) {
        super(cursor);
        int count = cursor.getCount();
        fromBalances = new long[count];
        toBalances = new long[count];

        LongOpenHashSet parentsOfListedSplits = new LongOpenHashSet();
        cursor.moveToPosition(-1);
        while (cursor.moveToNext()) {
            long parentId = cursor.getLong(BlotterColumns.parent_id.ordinal());
            if (parentId > 0) {
                parentsOfListedSplits.add(parentId);
            }
        }

        Long2LongOpenHashMap balances = new Long2LongOpenHashMap();
        for (int i = 0; i < count; i++) {
            int position = oldestFirst ? i : count - 1 - i;
            cursor.moveToPosition(position);

            long fromCurrencyId = cursor.getLong(BlotterColumns.from_account_currency_id.ordinal());
            long toCurrencyId = cursor.getLong(BlotterColumns.to_account_currency_id.ordinal());

            // a split parent is the sum of its children, do not count the same amount twice
            boolean countedByChildren = Category.isSplit(cursor.getLong(BlotterColumns.category_id.ordinal()))
                    && parentsOfListedSplits.contains(cursor.getLong(BlotterColumns._id.ordinal()));
            if (!countedByChildren) {
                balances.addTo(fromCurrencyId, cursor.getLong(BlotterColumns.from_amount.ordinal()));
                if (!transfersMirrored && cursor.getLong(BlotterColumns.to_account_id.ordinal()) > 0) {
                    balances.addTo(toCurrencyId, cursor.getLong(BlotterColumns.to_amount.ordinal()));
                }
            }
            fromBalances[position] = balances.get(fromCurrencyId);
            toBalances[position] = balances.get(toCurrencyId);
        }
        cursor.moveToPosition(-1);
    }

    @Override
    public long getLong(int columnIndex) {
        if (columnIndex == FROM_BALANCE) {
            return fromBalances[getPosition()];
        }
        if (columnIndex == TO_BALANCE) {
            return toBalances[getPosition()];
        }
        return super.getLong(columnIndex);
    }
}
