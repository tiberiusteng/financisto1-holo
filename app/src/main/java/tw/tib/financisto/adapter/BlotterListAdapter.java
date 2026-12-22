/*******************************************************************************
 * Copyright (c) 2010 Denis Solonenko.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the GNU Public License v2.0
 * which accompanies this distribution, and is available at
 * http://www.gnu.org/licenses/old-licenses/gpl-2.0.html
 *
 * Contributors:
 *     Denis Solonenko - initial API and implementation
 ******************************************************************************/
package tw.tib.financisto.adapter;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.format.DateUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.ResourceCursorAdapter;
import android.widget.TextView;

import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import tw.tib.financisto.Application;
import tw.tib.financisto.R;
import tw.tib.financisto.db.DatabaseAdapter;
import tw.tib.financisto.db.DatabaseHelper.BlotterColumns;
import static tw.tib.financisto.model.Category.isSplit;
import static tw.tib.financisto.model.Project.NO_PROJECT_ID;

import com.google.common.primitives.Longs;

import tw.tib.financisto.model.CategoryEntity;
import tw.tib.financisto.model.Currency;
import tw.tib.financisto.model.Tag;
import tw.tib.financisto.model.TransactionStatus;
import tw.tib.financisto.recur.Recurrence;
import tw.tib.financisto.utils.CurrencyCache;
import tw.tib.financisto.utils.MyPreferences;

import tw.tib.financisto.utils.TransactionTitleUtils;
import tw.tib.financisto.utils.Utils;

public class BlotterListAdapter extends ResourceCursorAdapter {
    private static final String TAG = "BlotterListAdapter";

    private final Date dt = new Date();

    protected final StringBuilder sb = new StringBuilder();
    protected final Drawable icBlotterIncome;
    protected final Drawable icBlotterExpense;
    protected final Drawable icBlotterTransfer;
    protected final Drawable icBlotterSplit;
    protected final Utils u;
    protected final DatabaseAdapter db;
    protected TransactionTitleUtils transactionTitleUtils;
    private final int colors[];


    private final int pendingBackgroundColor;
    private final int clearedBackgroundColor;
    private final int reconciledBackgroundColor;
    protected final int highlightBackgroundColor;
    protected final int subtotalBackgroundColor;
    protected final int projectColor;
    protected final int noteColor;
    protected final int dateColor;
    protected final int dateWeekendColor;
    protected final int defaultTagColor;

    private boolean allChecked = true;
    private final HashMap<Long, Boolean> checkedItems = new HashMap<Long, Boolean>();

    protected boolean showFullNote;
    protected boolean showRunningBalance;
    protected boolean showProject;
    protected boolean colorizeWeekendDate;
    protected boolean showTimeOfDay;

    protected boolean highlightCopiedUnedited;
    protected final Long2LongOpenHashMap copiedUneditedTransactions;
    protected final long listAdapterTimestamp;

    protected Map<String, Tag> tagFromTitle;

    protected long highlightTransactionId = -1;

    private Set<String> subtotalRows = Collections.emptySet();

    public BlotterListAdapter(Context context, DatabaseAdapter db, Cursor c) {
        this(context, db, R.layout.blotter_list_item, c, false);
    }

    public BlotterListAdapter(Context context, DatabaseAdapter db, int layoutId, Cursor c) {
        this(context, db, layoutId, c, false);
    }

    public BlotterListAdapter(Context context, DatabaseAdapter db, int layoutId, Cursor c, boolean autoRequery) {
        super(context, layoutId, c, autoRequery);
        this.icBlotterIncome = context.getResources().getDrawable(R.drawable.ic_action_arrow_left_bottom);
        this.icBlotterExpense = context.getResources().getDrawable(R.drawable.ic_action_arrow_right_top);
        this.icBlotterTransfer = context.getResources().getDrawable(R.drawable.ic_action_arrow_top_down);
        this.icBlotterSplit = context.getResources().getDrawable(R.drawable.ic_action_share);
        this.u = new Utils(context);
        this.colors = Utils.getTransactionStatusColors(context);
        this.projectColor = context.getResources().getColor(R.color.project_color);
        this.pendingBackgroundColor = context.getResources().getColor(R.color.pending_transaction_background);
        this.clearedBackgroundColor = context.getResources().getColor(R.color.cleared_transaction_background);
        this.reconciledBackgroundColor = context.getResources().getColor(R.color.reconciled_transaction_background);
        this.highlightBackgroundColor = context.getResources().getColor(R.color.highlight_background);
        this.subtotalBackgroundColor = context.getResources().getColor(R.color.subtotal_background);
        this.noteColor = context.getResources().getColor(R.color.transaction_note);
        this.dateColor = context.getResources().getColor(R.color.transaction_date);
        this.dateWeekendColor = context.getResources().getColor(R.color.transaction_date_weekend);
        this.defaultTagColor = context.getColor(R.color.tag_pill_bg);
        this.copiedUneditedTransactions = Application.getCopiedUneditedTransactions();
        this.listAdapterTimestamp = System.currentTimeMillis();
        this.db = db;
        reloadPrefs(context);
    }

    public void reloadPrefs(Context context) {
        this.showFullNote = MyPreferences.isShowFullNoteInBlotter();
        this.showRunningBalance = MyPreferences.isShowRunningBalance();
        this.showProject = MyPreferences.isShowProjectInBlotter();
        this.colorizeWeekendDate = MyPreferences.isColorizeWeekendDate();
        this.showTimeOfDay = MyPreferences.isBlotterShowTimeOfDay();
        this.highlightCopiedUnedited = MyPreferences.isHighlightCopiedUneditedTransactions();
        this.transactionTitleUtils = new TransactionTitleUtils(context, MyPreferences.isColorizeBlotterItem());

        tagFromTitle = db.getAllTagByTitleMap();
    }

    protected boolean isShowRunningBalance() {
        return showRunningBalance;
    }

    @Override
    public View newView(Context context, Cursor cursor, ViewGroup parent) {
        View view = super.newView(context, cursor, parent);
        createHolder(view);
        return view;
    }

    private void createHolder(View view) {
        BlotterViewHolder h = new BlotterViewHolder(view);
        view.setTag(h);
    }

    @Override
    public void bindView(View view, Context context, Cursor cursor) {
        final BlotterViewHolder v = (BlotterViewHolder) view.getTag();
        bindView(v, context, cursor);
    }

    protected void bindView(final BlotterViewHolder v, Context context, Cursor cursor) {
        long toAccountId = cursor.getLong(BlotterColumns.to_account_id.ordinal());
        int isTemplate = cursor.getInt(BlotterColumns.is_template.ordinal());
        TextView noteView = isTemplate == 1 ? v.bottomView : v.centerView;
//        long t1, t2 = 0, t3, t4;
//        t1 = System.nanoTime();
        long transactionId = cursor.getLong(BlotterColumns._id.ordinal());
        boolean highlightUnedited = false;
        if (this.highlightCopiedUnedited) {
            long lastEditTimestamp = copiedUneditedTransactions.get(transactionId);
            if (lastEditTimestamp != 0) {
                if (listAdapterTimestamp - lastEditTimestamp < 86400_000) {
                    highlightUnedited = true;
                }
                else {
                    copiedUneditedTransactions.remove(transactionId);
                }
            }
        }
        if (isSubtotalRow(cursor)) {
            v.layout.setBackgroundColor(subtotalBackgroundColor);
        }
        else if (highlightUnedited || transactionId == highlightTransactionId) {
            v.layout.setBackgroundColor(highlightBackgroundColor);
        }
        else {
            v.layout.setBackgroundColor(0);
        }

        if (v.iconView2 != null) {
            long parentId = cursor.getLong(BlotterColumns.parent_id.ordinal());
            if (parentId == 0) {
                v.iconView2.setVisibility(View.GONE);
            } else {
                v.iconView2.setVisibility(View.VISIBLE);
                v.iconView2.setImageDrawable(icBlotterSplit);
                v.iconView2.setColorFilter(u.splitColor);
            }
        }

        if (toAccountId > 0) {
            v.topView.setText(R.string.transfer);
            if (v.secondaryView != null) v.secondaryView.setVisibility(View.GONE);

            String fromAccountTitle = cursor.getString(BlotterColumns.from_account_title.ordinal());
            String toAccountTitle = cursor.getString(BlotterColumns.to_account_title.ordinal());
            String note = cursor.getString(BlotterColumns.note.ordinal());
            String tags = cursor.getString(BlotterColumns.tags.ordinal());
            long categoryId = cursor.getLong(BlotterColumns.category_id.ordinal());
            String category = getCategoryTitle(cursor, categoryId);

            CharSequence text = transactionTitleUtils.generateTransactionTitle(true,
                    null, u.getTransferTitleText(fromAccountTitle, toAccountTitle), note, tags,
                    null, categoryId, category);
            noteView.setText(text);
            noteView.setTextColor(Color.WHITE);

            long fromCurrencyId = cursor.getLong(BlotterColumns.from_account_currency_id.ordinal());
            Currency fromCurrency = CurrencyCache.getCurrency(fromCurrencyId);
            long toCurrencyId = cursor.getLong(BlotterColumns.to_account_currency_id.ordinal());
            Currency toCurrency = CurrencyCache.getCurrency(toCurrencyId);

            long fromAmount = cursor.getLong(BlotterColumns.from_amount.ordinal());
            long toAmount = cursor.getLong(BlotterColumns.to_amount.ordinal());
            long fromBalance = cursor.getLong(BlotterColumns.from_account_balance.ordinal());
            long toBalance = cursor.getLong(BlotterColumns.to_account_balance.ordinal());
            u.setTransferAmountText(v.rightCenterView, fromCurrency, fromAmount, toCurrency, toAmount);
            if (v.rightView != null) {
                u.setTransferBalanceText(v.rightView, fromCurrency, fromBalance, toCurrency, toBalance);
            }
            v.iconView.setImageDrawable(icBlotterTransfer);
            v.iconView.setColorFilter(u.transferColor);
        } else {
            String fromAccountTitle = cursor.getString(BlotterColumns.from_account_title.ordinal());
            v.topView.setText(fromAccountTitle);
            setTransactionTitleText(cursor, noteView, v.secondaryView);
            sb.setLength(0);
            long fromCurrencyId = cursor.getLong(BlotterColumns.from_account_currency_id.ordinal());
            Currency fromCurrency = CurrencyCache.getCurrency(fromCurrencyId);
            long amount = cursor.getLong(BlotterColumns.from_amount.ordinal());
            long originalCurrencyId = cursor.getLong(BlotterColumns.original_currency_id.ordinal());
            if (originalCurrencyId > 0) {
                Currency originalCurrency = CurrencyCache.getCurrency(originalCurrencyId);
                long originalAmount = cursor.getLong(BlotterColumns.original_from_amount.ordinal());
                u.setAmountText(sb, v.rightCenterView, originalCurrency, originalAmount, fromCurrency, amount, true);
            } else {
                u.setAmountText(sb, v.rightCenterView, fromCurrency, amount, true);
            }
            long categoryId = cursor.getLong(BlotterColumns.category_id.ordinal());
            if (isSplit(categoryId)) {
                v.iconView.setImageDrawable(icBlotterSplit);
                v.iconView.setColorFilter(u.splitColor);
            } else if (amount == 0) {
                int categoryType = cursor.getInt(BlotterColumns.category_type.ordinal());
                if (categoryType == CategoryEntity.TYPE_INCOME) {
                    v.iconView.setImageDrawable(icBlotterIncome);
                    v.iconView.setColorFilter(u.positiveColor);
                } else if (categoryType == CategoryEntity.TYPE_EXPENSE) {
                    v.iconView.setImageDrawable(icBlotterExpense);
                    v.iconView.setColorFilter(u.negativeColor);
                }
            } else {
                if (amount > 0) {
                    v.iconView.setImageDrawable(icBlotterIncome);
                    v.iconView.setColorFilter(u.positiveColor);
                } else if (amount < 0) {
                    v.iconView.setImageDrawable(icBlotterExpense);
                    v.iconView.setColorFilter(u.negativeColor);
                }
            }

//            long t6 = System.nanoTime();
//            Log.d(getClass().getSimpleName(), "bindView iconView " + (t6 - t5) / 1000 + " us");

            if (v.rightView != null) {
                long balance = cursor.getLong(BlotterColumns.from_account_balance.ordinal());
                v.rightView.setText(Utils.amountToString(fromCurrency, balance, false));
            }
        }

        if (v.top2View != null) {
            long projectId = cursor.getLong(BlotterColumns.project_id.ordinal());
            if (projectId == NO_PROJECT_ID || showProject == false) {
                v.top2View.setVisibility(View.GONE);
            } else {
                v.top2View.setVisibility(View.VISIBLE);
                v.top2View.setTextColor(projectColor);
                v.top2View.setText(cursor.getString(BlotterColumns.project.ordinal()));
            }
        }

        if (v.top3View != null) {
            String tags = cursor.getString(BlotterColumns.tags.ordinal());
            if (tags != null) {
                var ssb = new SpannableStringBuilder();
                boolean started = false;
                for (String tag : tags.split("\n")) {
                    String trimmed = tag.trim();
                    if (!trimmed.isEmpty()) {
                        if (started) {
                            ssb.append(" ");
                        }
                        else {
                            started = true;
                        }
                        Tag tagEntity = tagFromTitle.get(trimmed);
                        int tagColor = tagEntity == null ? defaultTagColor : tagEntity.getColorInt();
                        ssb.append(" " + trimmed + " ", new BackgroundColorSpan(tagColor), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                v.top3View.setVisibility(View.VISIBLE);
                v.top3View.setText(ssb);
            }
            else {
                v.top3View.setVisibility(View.GONE);
            }
        }

        setIndicatorColor(v, cursor);
        if (isTemplate == 1) {
            String templateName = cursor.getString(BlotterColumns.template_name.ordinal());
            v.centerView.setText(templateName);
        } else {
            String recurrence = cursor.getString(BlotterColumns.recurrence.ordinal());
            if (isTemplate == 2 && recurrence != null) {
                Recurrence r = Recurrence.parse(recurrence);
                v.bottomView.setText(r.toInfoString(context));
                v.bottomView.setTextColor(v.topView.getTextColors().getDefaultColor());
            } else {
                long date = cursor.getLong(BlotterColumns.datetime.ordinal());
                dt.setTime(date);
                int dateTimeFlags = DateUtils.FORMAT_SHOW_DATE|DateUtils.FORMAT_SHOW_WEEKDAY|DateUtils.FORMAT_ABBREV_WEEKDAY|DateUtils.FORMAT_ABBREV_MONTH;
                if (showTimeOfDay) {
                    dateTimeFlags |= DateUtils.FORMAT_SHOW_TIME;
                }
                String t = DateUtils.formatDateTime(context, dt.getTime(), dateTimeFlags);
                v.bottomView.setText(t);

                if (isTemplate == 0 && date > System.currentTimeMillis()) {
                    u.setFutureTextColor(v.bottomView);
                } else {
                    Calendar cal = Calendar.getInstance();
                    cal.setTimeInMillis(date);
                    int dayOfWeek = cal.get(Calendar.DAY_OF_WEEK);
                    if (colorizeWeekendDate && (dayOfWeek == Calendar.SUNDAY || dayOfWeek == Calendar.SATURDAY)) {
                        v.bottomView.setTextColor(dateWeekendColor);
                    } else {
                        v.bottomView.setTextColor(dateColor);
                    }
                }
            }
        }
        removeRightViewIfNeeded(v);
        if (v.checkBox != null) {
            //final long parent = cursor.getLong(BlotterColumns.parent_id.ordinal());
            //final long id = parent > 0 ? parent : cursor.getLong(BlotterColumns._id.ordinal());
            final long id = cursor.getLong(BlotterColumns._id.ordinal());
            v.checkBox.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View arg0) {
                    updateCheckedState(id, allChecked ^ v.checkBox.isChecked());
                }
            });
            boolean isChecked = getCheckedState(id);
            v.checkBox.setChecked(isChecked);
        }
    }

    private void setTransactionTitleText(Cursor cursor, TextView noteView, TextView secondaryView) {
        sb.setLength(0);
        String payee = cursor.getString(BlotterColumns.payee.ordinal());
        String note = cursor.getString(BlotterColumns.note.ordinal());
        String tags = cursor.getString(BlotterColumns.tags.ordinal());
        long locationId = cursor.getLong(BlotterColumns.location_id.ordinal());
        String location = getLocationTitle(cursor, locationId);
        long categoryId = cursor.getLong(BlotterColumns.category_id.ordinal());
        String category = getCategoryTitle(cursor, categoryId);
        CharSequence text = transactionTitleUtils.generateTransactionTitle(false, payee, null, (secondaryView != null && showFullNote) ? null : note, tags, location, categoryId, category);
        noteView.setText(text);
        noteView.setTextColor(Color.WHITE);
        if (secondaryView != null && showFullNote && note != null && !note.isEmpty()) {
            secondaryView.setVisibility(View.VISIBLE);
            secondaryView.setText(new SpannableStringBuilder().append(note, new ForegroundColorSpan(noteColor), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE));
        }
        else if (secondaryView != null) {
            secondaryView.setVisibility(View.GONE);
        }
    }

    private String getCategoryTitle(Cursor cursor, long categoryId) {
        String category = "";
        if (categoryId != 0) {
            category = cursor.getString(BlotterColumns.category_title.ordinal());
        }
        return category;
    }

    private String getLocationTitle(Cursor cursor, long locationId) {
        String location = "";
        if (locationId > 0) {
            location = cursor.getString(BlotterColumns.location.ordinal());
        }
        return location;
    }

    void removeRightViewIfNeeded(BlotterViewHolder v) {
        if (v.rightView != null) {
            if (isShowRunningBalance()) {
                v.rightView.setVisibility(View.VISIBLE);
            }
            else {
                v.rightView.setVisibility(View.GONE);
            }
        }
    }

    void setIndicatorColor(BlotterViewHolder v, Cursor cursor) {
        TransactionStatus status = TransactionStatus.valueOf(cursor.getString(BlotterColumns.status.ordinal()));
        v.indicator.setBackgroundColor(colors[status.ordinal()]);
    }

    private boolean getCheckedState(long id) {
        return checkedItems.get(id) == null == allChecked;
    }

    private void updateCheckedState(long id, boolean checked) {
        if (checked) {
            checkedItems.put(id, true);
        } else {
            checkedItems.remove(id);
        }
    }

    public int getCheckedCount() {
        return allChecked ? getCount() - checkedItems.size() : checkedItems.size();
    }

    public void checkAll() {
        allChecked = true;
        checkedItems.clear();
        notifyDataSetInvalidated();
    }

    public void uncheckAll() {
        allChecked = false;
        checkedItems.clear();
        notifyDataSetInvalidated();
    }

    public static class BlotterViewHolder {

        public final View layout;
        public final TextView indicator;
        public final TextView topView;
        public final TextView top2View;
        public final TextView top3View;
        public final TextView centerView;
        public final TextView bottomView;
        public final TextView rightCenterView;
        public final TextView rightView;
        public final TextView secondaryView;
        public final ImageView iconView;
        public final ImageView iconView2;
        public final CheckBox checkBox;

        public BlotterViewHolder(View view) {
            layout = view.findViewById(R.id.layout);
            indicator = view.findViewById(R.id.indicator);
            topView = view.findViewById(R.id.top);
            top2View = view.findViewById(R.id.top2);
            top3View = view.findViewById(R.id.top3);
            centerView = view.findViewById(R.id.center);
            bottomView = view.findViewById(R.id.bottom);
            rightCenterView = view.findViewById(R.id.right_center);
            rightView = view.findViewById(R.id.right);
            secondaryView = view.findViewById(R.id.secondary);
            iconView = view.findViewById(R.id.right_top);
            iconView2 = view.findViewById(R.id.right_top_2);
            checkBox = view.findViewById(R.id.cb);
        }

    }

    public long[] getAllCheckedIds() {
        int checkedCount = getCheckedCount();
        var ids = new HashSet<Long>();
        if (allChecked) {
            int count = getCount();
            boolean addAll = count == checkedCount;
            for (int i = 0; i < count; i++) {
                long id = getItemId(i);
                boolean checked = addAll || getCheckedState(id);
                if (checked) {
                    ids.add(id);
                }
            }
        } else {
            ids.addAll(checkedItems.keySet());
        }
        return Longs.toArray(ids);
    }

    public void setHighlightTransactionId(long id) {
        highlightTransactionId = id;
    }

    /**
     * Identifies a blotter row. Transaction id alone is not enough: views listing both
     * sides of a transfer return two rows with the same id but different accounts.
     */
    public static String getRowKey(Cursor cursor) {
        return cursor.getLong(BlotterColumns._id.ordinal())
                + ":" + cursor.getLong(BlotterColumns.from_account_id.ordinal());
    }

    /**
     * @param rowKeys keys (see {@link #getRowKey}) of rows selected for subtotal; the set is
     *                not copied, call notifyDataSetChanged() after changing it
     */
    public void setSubtotalRows(Set<String> rowKeys) {
        subtotalRows = rowKeys;
    }

    protected boolean isSubtotalRow(Cursor cursor) {
        return !subtotalRows.isEmpty() && subtotalRows.contains(getRowKey(cursor));
    }
}
