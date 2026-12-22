package tw.tib.financisto.activity;

import static android.app.Activity.RESULT_FIRST_USER;
import static android.app.Activity.RESULT_OK;
import static android.content.Context.MODE_PRIVATE;

import static java.lang.String.format;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.CursorAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ListAdapter;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.Insets;
import androidx.core.view.MenuProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.Lifecycle;
import androidx.loader.content.Loader;

import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import greendroid.widget.QuickActionGrid;
import greendroid.widget.QuickActionWidget;
import tw.tib.financisto.Application;
import tw.tib.financisto.R;
import tw.tib.financisto.adapter.BlotterListAdapter;
import tw.tib.financisto.adapter.TransactionsListAdapter;
import tw.tib.financisto.blotter.AccountTotalCalculationTask;
import tw.tib.financisto.blotter.BlotterFilter;
import tw.tib.financisto.blotter.BlotterTotalCalculationTask;
import tw.tib.financisto.blotter.QueriedRunningBalanceCursor;
import tw.tib.financisto.blotter.TotalCalculationTask;
import tw.tib.financisto.db.DatabaseHelper;
import tw.tib.financisto.dialog.TransactionInfoDialog;
import tw.tib.financisto.filter.Criterion;
import tw.tib.financisto.filter.DateTimeCriterion;
import tw.tib.financisto.filter.WhereFilter;
import tw.tib.financisto.db.DatabaseAdapter;
import tw.tib.financisto.model.Account;
import tw.tib.financisto.model.AccountType;
import tw.tib.financisto.model.Budget;
import tw.tib.financisto.model.Total;
import tw.tib.financisto.model.Transaction;
import tw.tib.financisto.model.TransactionAttribute;
import tw.tib.financisto.rates.ExchangeRate;
import tw.tib.financisto.rates.ExchangeRateProvider;
import tw.tib.financisto.utils.CurrencyCache;
import tw.tib.financisto.utils.IntegrityCheckRunningBalance;
import tw.tib.financisto.utils.MenuItemInfo;
import tw.tib.financisto.utils.MyPreferences;
import tw.tib.financisto.utils.PinProtection;
import tw.tib.financisto.utils.Utils;
import tw.tib.financisto.view.NodeInflater;
import tw.tib.orb.EntityManager;

public class BlotterFragment extends AbstractListFragment<Cursor> implements BlotterOperations.BlotterOperationsCallback {
    private String TAG = getClass().getSimpleName();

    public static final String MAIN_BLOTTER = "mainBlotter";
    public static final String EXTRA_FILTER_ACCOUNTS = "filterAccounts";
    public static final String GO_TO_TRANSACTION = "goToTransaction";
    /** Set when opened from a report: running balance is calculated from the listed transactions only */
    public static final String EXTRA_QUERIED_RUNNING_BALANCE = "queriedRunningBalance";

    private static final int NEW_TRANSACTION_REQUEST = 1;
    private static final int NEW_TRANSFER_REQUEST = 3;
    private static final int NEW_TRANSACTION_FROM_TEMPLATE_REQUEST = 5;
    private static final int MONTHLY_VIEW_REQUEST = 6;
    private static final int BILL_PREVIEW_REQUEST = 7;
    private static final int SHOW_TOTALS_REQUEST = 8;

    protected static final int FILTER_REQUEST = 6;
    private static final int MENU_DUPLICATE = MENU_ADD + 1;
    private static final int MENU_SAVE_AS_TEMPLATE = MENU_ADD + 2;
    private static final int MENU_SHOW_IN_ACCOUNT_BLOTTER = MENU_ADD + 3;
    private static final int MENU_CHANGE_TO_TRANSACTION = MENU_ADD + 4;
    private static final int MENU_CHANGE_TO_TRANSFER = MENU_ADD + 5;
    private static final int MENU_SUBTOTAL = MENU_ADD + 6;

    protected TextView totalText;
    protected TextView emptyText;
    protected TextView period;
    protected ProgressBar progressBar;

    protected ImageButton bFilter;
    protected ImageButton bTransfer;
    protected ImageButton bTemplate;
    protected ImageButton bSearch;
    protected ImageButton bGoToToday;
//    protected ImageButton bMenu;

    protected QuickActionGrid transactionActionGrid;
    protected QuickActionGrid addButtonActionGrid;

    private TotalCalculationTask calculationTask;

    protected boolean mainBlotter;
    protected WhereFilter blotterFilter = WhereFilter.empty();

    protected static final long BEFORE_INITIAL_LOAD = -1;
    protected long lastTxId = BEFORE_INITIAL_LOAD;
    protected long lastDay = BEFORE_INITIAL_LOAD;

    protected boolean isAccountBlotter = false;
    protected boolean showAllBlotterButtons = true;
    protected boolean isQuickMenuEnabledForTransaction = false;
    protected boolean isQuickMenuShowAdditionalTransactionStatus = false;
    protected boolean isQuickMenuShowDuplicateKeepTime = false;
    protected boolean isQuickMenuShowDuplicateKeepDateTime = false;

    protected OnBackPressedCallback backCallback;

    private static final Pattern amountSearchPattern = Pattern.compile("^([<>])?(\\d+(?:\\.\\d+)?)(?:~(\\d+(?:\\.\\d+)?))?$");

    private NodeInflater inflater;
    private long selectedId = -1;
    private long duplicatedTransactionId = -1;

    private record SubtotalItem(long currencyId, long amount) {}

    // in subtotal mode, tapping list entries selects them, and the total shows
    // the sum of from amount of selected entries
    private boolean subtotalMode = false;
    // selected entries, by BlotterListAdapter.getRowKey()
    protected final Map<String, SubtotalItem> subtotalItems = new HashMap<>();
    // currency of last tapped entry, used to display zero when nothing is selected
    private long subtotalCurrencyId;
    private ExchangeRateProvider subtotalRates;

    public BlotterFragment(int layoutId) {
        super(layoutId);
    }

    public BlotterFragment() {
        super(R.layout.blotter);
    }

    public BlotterFragment(boolean mainBlotter) {
        super(R.layout.blotter);
        this.mainBlotter = mainBlotter;
    }

    protected void calculateTotals(WhereFilter filter) {
        stopCalculatingTotals();
        if (subtotalMode) {
            // total is showing the subtotal of selected transactions
            return;
        }
        calculationTask = createTotalCalculationTask(filter);
        if (calculationTask != null) {
            calculationTask.execute();
        }
    }

    private void stopCalculatingTotals() {
        if (calculationTask != null) {
            calculationTask.stop();
            calculationTask.cancel(true);
            calculationTask = null;
        }
    }

    protected TotalCalculationTask createTotalCalculationTask(WhereFilter filter) {
        Context context = getContext();
        if (context == null) {
            return null;
        }
        context = context.getApplicationContext();
        if (filter.getAccountId() > 0) {
            return new AccountTotalCalculationTask(context, db, filter, totalText);
        } else {
            return new BlotterTotalCalculationTask(context, db, filter, totalText);
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater layoutInflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = super.onCreateView(layoutInflater, container, savedInstanceState);
        inflater = new NodeInflater(layoutInflater);
        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        Bundle args = getArguments();
        if (args != null) {
            blotterFilter = WhereFilter.fromBundle(args);
            isAccountBlotter = args.getBoolean(BlotterFilterActivity.IS_ACCOUNT_FILTER, false);
        }
        if (savedInstanceState != null) {
            mainBlotter = savedInstanceState.getBoolean(MAIN_BLOTTER);
            blotterFilter = WhereFilter.fromBundle(savedInstanceState);
        }
        if (mainBlotter && blotterFilter.isEmpty()) {
            blotterFilter = WhereFilter.fromSharedPreferences(getContext().getSharedPreferences(this.getClass().getName(), 0));
        }
        // onViewCreated will create and start loader, which will use blotterFilter prepared above
        super.onViewCreated(view, savedInstanceState);

        // Fast scroll is toggled dynamically: disabled while idle so the invisible
        // thumb no longer intercepts right-edge touches, enabled while scrolling.
        // MassOp / BudgetBlotter inherit this too.
        tw.tib.financisto.utils.SafeFastScroll.attach(getListView());

        if (!mainBlotter) {
            // non-main blotter is contained in BlotterActivity, with fragment container layout
            // having a toolbar
            var toolbar = (Toolbar) view.findViewById(R.id.toolbar);
            if (toolbar != null) {
                toolbar.setVisibility(View.VISIBLE);
                ((AppCompatActivity) getActivity()).setSupportActionBar(toolbar);

                ViewCompat.setOnApplyWindowInsetsListener(getView().findViewById(R.id.toolbar), (v, windowInsets) -> {
                    Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.statusBars()
                            | WindowInsetsCompat.Type.captionBar());
                    Log.d(TAG, format("insets.top: %s", insets.top));
                    if (v.getPaddingTop() == 0) {
                        var lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                        lp.height += insets.top;
                        v.setPadding(0, insets.top, 0, 0);
                        v.setLayoutParams(lp);
                    }
                    return WindowInsetsCompat.CONSUMED;
                });
            }
        }

        View vi = view.findViewById(R.id.bottom_bar);
        if (vi != null) {
            ViewCompat.setOnApplyWindowInsetsListener(vi, (v, windowInsets) -> {
                Insets insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.statusBars()
                        | WindowInsetsCompat.Type.captionBar()
                        | WindowInsetsCompat.Type.ime());
                Log.d(TAG, format("insets.bottom: %s", insets.bottom));
                v.setPadding(0, 0, 0, insets.bottom);
                return WindowInsetsCompat.CONSUMED;
            });
        }

        // The running balance warning can be fixed right here: tapping it runs Integrity Fix,
        // then reloads this list and checks again so the warning goes away.
        View integrityError = view.findViewById(R.id.integrity_error);
        if (integrityError != null) {
            integrityError.setOnClickListener(v -> MenuListItem.fixIntegrity(getContext(), () -> {
                recreateCursor();
                integrityCheck();
            }));
        }

        integrityCheck();

        backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                FrameLayout searchLayout = view.findViewById(R.id.search_text_frame);
                if (searchLayout != null && searchLayout.getVisibility() == View.VISIBLE) {
                    searchLayout.setVisibility(View.GONE);
                    updateBackCallback();
                }
                else if (subtotalMode) {
                    exitSubtotalMode();
                }
            }
        };

        getActivity().getOnBackPressedDispatcher().addCallback(backCallback);

        showAllBlotterButtons = !MyPreferences.isCollapseBlotterButtons();

        isQuickMenuEnabledForTransaction = MyPreferences.isQuickMenuEnabledForTransaction();
        isQuickMenuShowAdditionalTransactionStatus = MyPreferences.isQuickMenuShowAdditionalTransactionStatus();
        isQuickMenuShowDuplicateKeepTime = MyPreferences.isQuickMenuShowDuplicateKeepTime();
        isQuickMenuShowDuplicateKeepDateTime = MyPreferences.isQuickMenuShowDuplicateKeepDateTime();

        if (showAllBlotterButtons) {
            bTransfer = view.findViewById(R.id.bTransfer);
            if (bTransfer != null) {
                bTransfer.setVisibility(View.VISIBLE);
                bTransfer.setOnClickListener(arg0 -> addItem(NEW_TRANSFER_REQUEST, TransferActivity.class));
            }

            bTemplate = view.findViewById(R.id.bTemplate);
            if (bTemplate != null) {
                bTemplate.setVisibility(View.VISIBLE);
                bTemplate.setOnClickListener(v -> createFromTemplate());
            }
        }

        bFilter = view.findViewById(R.id.bFilter);
        if (bFilter != null) {
            bFilter.setOnClickListener(v -> {
                Intent intent = new Intent(getContext(), BlotterFilterActivity.class);
                blotterFilter.toIntent(intent);
                intent.putExtra(BlotterFilterActivity.IS_ACCOUNT_FILTER, isAccountBlotter && blotterFilter.getAccountId() > 0);
                startActivityForResult(intent, FILTER_REQUEST);
            });
        }

        totalText = view.findViewById(R.id.total);
        if (totalText != null) {
            totalText.setOnClickListener((v) -> {
                if (MyPreferences.isBlurBalances()) {
                    if (totalText.getPaint().getMaskFilter() != null) {
                        totalText.getPaint().setMaskFilter(null);
                        totalText.invalidate();
                    } else {
                        Utils.applyBlur(getView().findViewById(R.id.total));
                    }
                }
                else if (!subtotalMode) {
                    showTotals();
                }
            });
            totalText.setOnLongClickListener((v) -> {
                if (!subtotalMode) {
                    showTotals();
                }
                return true;
            });
        }

        emptyText = view.findViewById(android.R.id.empty);
        period = view.findViewById(R.id.period);
        progressBar = view.findViewById(android.R.id.progress);

        bSearch = view.findViewById(R.id.bSearch);
        if (bSearch != null) {
            bSearch.setOnClickListener(method -> {
                EditText searchText = view.findViewById(R.id.search_text);
                FrameLayout searchLayout = view.findViewById(R.id.search_text_frame);
                ImageButton searchTextClearButton = view.findViewById(R.id.search_text_clear);
                InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);

                searchText.setOnFocusChangeListener((v, b) -> {
                    if (!v.hasFocus()) {
                        imm.hideSoftInputFromWindow(searchLayout.getWindowToken(), 0);
                    }
                });

                searchTextClearButton.setOnClickListener(v -> {
                    searchText.setText("");
                });

                if (searchLayout.getVisibility() == View.VISIBLE) {
                    imm.hideSoftInputFromWindow(searchLayout.getWindowToken(), 0);
                    searchLayout.setVisibility(View.GONE);
                    updateBackCallback();
                    return;
                }

                searchLayout.setVisibility(View.VISIBLE);
                searchText.requestFocusFromTouch();
                imm.showSoftInput(searchText, InputMethodManager.SHOW_IMPLICIT);
                updateBackCallback();

                searchText.addTextChangedListener(new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                    }

                    @Override
                    public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                    }

                    @Override
                    public void afterTextChanged(Editable editable) {
                        ImageButton clearButton = view.findViewById(R.id.search_text_clear);
                        String text = editable.toString();
                        blotterFilter.remove(BlotterFilter.NOTE);
                        while (blotterFilter.remove(BlotterFilter.FROM_AMOUNT) != null);
                        while (blotterFilter.remove(BlotterFilter.ORIGINAL_FROM_AMOUNT) != null);

                        if (!text.isEmpty()) {
                            Criterion amount = null;
                            Matcher m = amountSearchPattern.matcher(text);
                            if (m.matches()) {
                                if (m.group(1) == null && m.group(3) == null) {
                                    // 123.45
                                    String val = Double.toString(Math.floor(Double.parseDouble(m.group(2)) * 100));
                                    amount = Criterion.or(
                                            Criterion.eq(BlotterFilter.FROM_AMOUNT, val),
                                            Criterion.eq(BlotterFilter.FROM_AMOUNT, "-" + val),
                                            Criterion.eq(BlotterFilter.ORIGINAL_FROM_AMOUNT, val),
                                            Criterion.eq(BlotterFilter.ORIGINAL_FROM_AMOUNT, "-" + val));
                                }
                                else if (m.group(3) == null) {
                                    // >123.45, <123.45
                                    String val = Double.toString(Math.floor(Double.parseDouble(m.group(2)) * 100));
                                    if (m.group(1).equals("<")) {
                                        amount = Criterion.or(
                                                Criterion.and(
                                                        Criterion.lt(BlotterFilter.FROM_AMOUNT, val),
                                                        Criterion.gt(BlotterFilter.FROM_AMOUNT, "0")),
                                                Criterion.and(
                                                        Criterion.gt(BlotterFilter.FROM_AMOUNT, "-" + val),
                                                        Criterion.lt(BlotterFilter.FROM_AMOUNT, "0")),
                                                Criterion.and(
                                                        Criterion.lt(BlotterFilter.ORIGINAL_FROM_AMOUNT, val),
                                                        Criterion.gt(BlotterFilter.ORIGINAL_FROM_AMOUNT, "0")),
                                                Criterion.and(
                                                        Criterion.gt(BlotterFilter.ORIGINAL_FROM_AMOUNT, "-" + val),
                                                        Criterion.lt(BlotterFilter.ORIGINAL_FROM_AMOUNT, "0")));
                                    }
                                    else if (m.group(1).equals(">")) {
                                        amount = Criterion.or(
                                                Criterion.gt(BlotterFilter.FROM_AMOUNT, val),
                                                Criterion.lt(BlotterFilter.FROM_AMOUNT, "-" + val),
                                                Criterion.gt(BlotterFilter.ORIGINAL_FROM_AMOUNT, val),
                                                Criterion.lt(BlotterFilter.ORIGINAL_FROM_AMOUNT, "-" + val));
                                    }
                                }
                                else if (m.group(1) == null) {
                                    // 100~900
                                    String val2 = Double.toString(Math.floor(Double.parseDouble(m.group(2)) * 100));
                                    String val3 = Double.toString(Math.floor(Double.parseDouble(m.group(3)) * 100));
                                    amount = Criterion.or(
                                            Criterion.btw(BlotterFilter.FROM_AMOUNT, val2, val3),
                                            Criterion.btw(BlotterFilter.FROM_AMOUNT, "-" + val3, "-" + val2),
                                            Criterion.btw(BlotterFilter.ORIGINAL_FROM_AMOUNT, val2, val3),
                                            Criterion.btw(BlotterFilter.ORIGINAL_FROM_AMOUNT, "-" + val3, "-" + val2));
                                }
                            }
                            String likePattern = format("%%%s%%", text);
                            if (amount == null) {
                                blotterFilter.eq(Criterion.or(
                                        Criterion.like(BlotterFilter.NOTE, likePattern),
                                        Criterion.like(BlotterFilter.PAYEE, likePattern),
                                        Criterion.like(BlotterFilter.CATEGORY_NAME, likePattern)
                                ));
                            }
                            else {
                                blotterFilter.eq(Criterion.or(
                                        amount,
                                        Criterion.like(BlotterFilter.NOTE, likePattern),
                                        Criterion.like(BlotterFilter.PAYEE, likePattern),
                                        Criterion.like(BlotterFilter.CATEGORY_NAME, likePattern)
                                ));
                            }


                            clearButton.setVisibility(View.VISIBLE);
                        } else {
                            clearButton.setVisibility(View.GONE);
                        }

                        recreateCursor();
                        applyFilter();
                        saveFilter();
                    }
                });

                if (blotterFilter.get(BlotterFilter.NOTE) != null) {
                    String searchFilterText = blotterFilter.get(BlotterFilter.NOTE).getStringValue();
                    if (!searchFilterText.isEmpty()) {
                        searchFilterText = searchFilterText.substring(1, searchFilterText.length() - 1);
                        searchText.setText(searchFilterText);
                    }
                }
            });
        }

        bGoToToday = view.findViewById(R.id.bToday);
        if (MyPreferences.isShowGoToTodayButton() && bGoToToday != null) {
            bGoToToday.setVisibility(View.VISIBLE);
            bGoToToday.setOnClickListener(v -> {
                if (adapter == null) return;
                var cursor = ((BlotterListAdapter) adapter).getCursor();
                Calendar today = Calendar.getInstance();
                today.set(Calendar.HOUR, 0);
                today.set(Calendar.MINUTE, 0);
                today.set(Calendar.SECOND, 0);
                today.set(Calendar.MILLISECOND, 0);
                long todayStart = today.getTimeInMillis();
                long todayEnd = todayStart + 86400000;
                boolean asc = (blotterFilter.getSortOrder().contains(BlotterFilter.SORT_OLDER_TO_NEWER));
                int pos;
                if (asc) {
                    cursor.moveToLast();
                    pos = cursor.getCount() - 1;
                }
                else {
                    cursor.moveToFirst();
                    pos = 0;
                }
                while (!cursor.isAfterLast() && !cursor.isBeforeFirst()) {
                    long txTime = cursor.getLong(DatabaseHelper.BlotterColumns.datetime.ordinal());
                    if (txTime < todayEnd) {
                        break;
                    }
                    if (asc) {
                        cursor.moveToPrevious();
                        pos -= 1;
                    }
                    else {
                        cursor.moveToNext();
                        pos += 1;
                    }
                }
                setSelection(pos);
            });
        }
        else if (bGoToToday != null) {
            bGoToToday.setVisibility(View.GONE);
        }

        applyFilter();
        prepareTransactionActionGrid();
        prepareAddButtonActionGrid();

        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                if (isAccountBlotter) {
                    long accountId = blotterFilter.getAccountId();
                    if (accountId != -1) {
                        // get account type
                        Account account = db.getAccount(accountId);
                        AccountType type = AccountType.valueOf(account.type);
                        if (type.isCreditCard) {
                            // Show menu for Credit Cards - bill
                            menuInflater.inflate(R.menu.ccard_blotter_menu, menu);
                        } else {
                            // Show menu for other accounts - monthly view
                            menuInflater.inflate(R.menu.blotter_menu, menu);
                        }
                    }
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                long accountId = blotterFilter.getAccountId();
                Intent intent = new Intent(getContext(), MonthlyViewActivity.class);
                intent.putExtra(MonthlyViewActivity.ACCOUNT_EXTRA, accountId);

                switch (menuItem.getItemId()) {
                    case R.id.opt_menu_month:
                        // call credit card bill activity sending account id
                        intent.putExtra(MonthlyViewActivity.BILL_PREVIEW_EXTRA, false);
                        startActivityForResult(intent, MONTHLY_VIEW_REQUEST);
                        return true;

                    case R.id.opt_menu_bill:
                        if (accountId != -1) {
                            Account account = db.getAccount(accountId);

                            // call credit card bill activity sending account id
                            if (account.paymentDay > 0 && account.closingDay > 0) {
                                intent.putExtra(MonthlyViewActivity.BILL_PREVIEW_EXTRA, true);
                                startActivityForResult(intent, BILL_PREVIEW_REQUEST);
                            } else {
                                // display message: need payment and closing day
                                AlertDialog.Builder dlgAlert = new AlertDialog.Builder(getContext());
                                dlgAlert.setMessage(R.string.statement_error);
                                dlgAlert.setTitle(R.string.ccard_statement);
                                dlgAlert.setPositiveButton(R.string.ok, null);
                                dlgAlert.setCancelable(true);
                                dlgAlert.create().show();
                            }
                        }
                        return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    protected void showTotals() {
        Intent intent = new Intent(getContext(), BlotterTotalsDetailsActivity.class);
        blotterFilter.toIntent(intent);
        startActivityForResult(intent, SHOW_TOTALS_REQUEST);
    }

    protected void prepareTransactionActionGrid() {
        transactionActionGrid = new QuickActionGrid(getContext());
        transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_info, R.string.info));
        transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_edit, R.string.edit));
        transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_trash, R.string.delete));
        if (isQuickMenuShowAdditionalTransactionStatus) {
            transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_status_restored, MyQuickAction.NO_FILTER, R.string.transaction_status_restored));
            transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_status_pending, MyQuickAction.NO_FILTER, R.string.transaction_status_pending));
            transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_status_empty, MyQuickAction.NO_FILTER, R.string.transaction_status_unreconciled));
        }
        transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_copy, R.string.duplicate));
        transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_status_cleared, MyQuickAction.NO_FILTER, R.string.clear));
        transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_status_reconciled, MyQuickAction.NO_FILTER, R.string.reconcile));
        if (isQuickMenuShowDuplicateKeepTime) {
            transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_copy_keep_time, MyQuickAction.NO_FILTER, R.string.duplicate_keep_time));
        }
        if (isQuickMenuShowDuplicateKeepDateTime) {
            transactionActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_copy_keep_time, getResources().getColor(R.color.holo_orange_dark), R.string.duplicate_keep_date_time));
        }
        transactionActionGrid.setOnQuickActionClickListener(transactionActionListener);
    }

    private QuickActionWidget.OnQuickActionClickListener transactionActionListener = (widget, position, action) -> {
        int titleId = ((MyQuickAction) action).titleId;

        if (titleId == R.string.info) {
            showTransactionInfo(selectedId);
        }
        else if (titleId == R.string.edit) {
            editTransaction(selectedId);
        }
        else if (titleId == R.string.delete) {
            deleteTransaction(selectedId);
        }
        else if (titleId == R.string.transaction_status_restored) {
            restoreTransaction(selectedId);
        }
        else if (titleId == R.string.transaction_status_pending) {
            pendingTransaction(selectedId);
        }
        else if (titleId == R.string.transaction_status_unreconciled) {
            unreconcileTransaction(selectedId);
        }
        else if (titleId == R.string.duplicate) {
            duplicateTransaction(selectedId, 1);
        }
        else if (titleId == R.string.clear) {
            clearTransaction(selectedId);
        }
        else if (titleId == R.string.reconcile) {
            reconcileTransaction(selectedId);
        }
        else if (titleId == R.string.duplicate_keep_time) {
            duplicateTransactionKeepTime(selectedId);
        }
        else if (titleId == R.string.duplicate_keep_date_time) {
            duplicateTransactionKeepDateTime(selectedId);
        }
    };

    private void prepareAddButtonActionGrid() {
        addButtonActionGrid = new QuickActionGrid(getContext());
        addButtonActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.actionbar_add_big, R.string.transaction));
        addButtonActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.ic_action_transfer, R.string.transfer));
        if (addTemplateToAddButton()) {
            addButtonActionGrid.addQuickAction(new MyQuickAction(getContext(), R.drawable.actionbar_tiles_large, R.string.template));
        } else {
            addButtonActionGrid.setNumColumns(2);
        }
        addButtonActionGrid.setOnQuickActionClickListener(addButtonActionListener);
    }

    protected boolean addTemplateToAddButton() {
        return true;
    }

    private QuickActionWidget.OnQuickActionClickListener addButtonActionListener = (widget, position, action) -> {
        switch (position) {
            case 0:
                addItem(NEW_TRANSACTION_REQUEST, TransactionActivity.class);
                break;
            case 1:
                addItem(NEW_TRANSFER_REQUEST, TransferActivity.class);
                break;
            case 2:
                createFromTemplate();
                break;
        }
    };

    private void restoreTransaction(long selectedId) {
        new BlotterOperations(getContext(), this, db, selectedId).restoreTransaction();
        recreateCursor();
    }

    private void pendingTransaction(long selectedId) {
        new BlotterOperations(getContext(), this, db, selectedId).pendingTransaction();
        recreateCursor();
    }

    private void unreconcileTransaction(long selectedId) {
        new BlotterOperations(getContext(), this, db, selectedId).unreconcileTransaction();
        recreateCursor();
    }

    private void clearTransaction(long selectedId) {
        new BlotterOperations(getContext(), this, db, selectedId).clearTransaction();
        recreateCursor();
    }

    private void reconcileTransaction(long selectedId) {
        new BlotterOperations(getContext(), this, db, selectedId).reconcileTransaction();
        recreateCursor();
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        blotterFilter.toBundle(outState);
        outState.putBoolean(MAIN_BLOTTER, mainBlotter);
    }

    protected void createFromTemplate() {
        Intent intent = new Intent(getContext(), SelectTemplateActivity.class);
        startActivityForResult(intent, NEW_TRANSACTION_FROM_TEMPLATE_REQUEST);
    }

    @Override
    protected List<MenuItemInfo> createContextMenus(long id) {
        if (blotterFilter.isTemplate() || blotterFilter.isSchedule()) {
            return super.createContextMenus(id);
        } else {
            List<MenuItemInfo> menus = super.createContextMenus(id);
            if (totalText != null) {
                menus.add(0, new MenuItemInfo(MENU_SUBTOTAL, subtotalMode ? R.string.subtotal_exit : R.string.subtotal));
            }
            menus.add(new MenuItemInfo(MENU_DUPLICATE, R.string.duplicate));
            menus.add(new MenuItemInfo(MENU_SAVE_AS_TEMPLATE, R.string.save_as_template));
            menus.add(new MenuItemInfo(MENU_SHOW_IN_ACCOUNT_BLOTTER, R.string.transaction_show_in_account_blotter));
            Transaction t = db.getTransaction(id);
            if (t.isTransfer()) {
                menus.add(new MenuItemInfo(MENU_CHANGE_TO_TRANSACTION, R.string.change_to_transaction));
            }
            else {
                menus.add(new MenuItemInfo(MENU_CHANGE_TO_TRANSFER, R.string.change_to_transfer));
            }
            return menus;
        }
    }

    @Override
    public boolean onPopupItemSelected(int itemId, View view, int position, long id) {
        Transaction t;
        Account fromAccount, toAccount = null;

        if (!super.onPopupItemSelected(itemId, view, position, id)) {
            switch (itemId) {
                case MENU_DUPLICATE:
                    duplicateTransaction(id, 1);
                    return true;
                case MENU_SAVE_AS_TEMPLATE:
                    new BlotterOperations(getContext(), this, db, id).duplicateAsTemplate();
                    Toast.makeText(getContext(), R.string.save_as_template_success, Toast.LENGTH_SHORT).show();
                    return true;
                case MENU_SHOW_IN_ACCOUNT_BLOTTER:
                    t = db.getTransaction(id);
                    fromAccount = db.getAccount(t.fromAccountId);
                    Intent intent = new Intent(getContext(), BlotterActivity.class);
                    Criterion.eq(BlotterFilter.FROM_ACCOUNT_ID, String.valueOf(fromAccount.id))
                            .toIntent(fromAccount.title, intent);
                    intent.putExtra(BlotterFilterActivity.IS_ACCOUNT_FILTER, true);
                    intent.putExtra(GO_TO_TRANSACTION, id);
                    startActivity(intent);
                    return true;
                case MENU_SUBTOTAL:
                    if (subtotalMode) {
                        exitSubtotalMode();
                    } else {
                        enterSubtotalMode(position, id);
                    }
                    return true;
                case MENU_CHANGE_TO_TRANSACTION:
                case MENU_CHANGE_TO_TRANSFER:
                    // transfers in database is always stored as
                    // from_account_id (negative amount) -> to_account_id (positive amount)
                    // when the blotter is showing to_account_id, we want converted transaction
                    // stay at the same account
                    long blotterAccountId = blotterFilter.getAccountId();
                    t = db.getTransaction(id);
                    fromAccount = db.getAccount(t.fromAccountId);

                    var attrsMap = db.getAllAttributesForTransaction(id);
                    var attrs = new LinkedList<TransactionAttribute>();
                    for (Map.Entry<Long, String> attr : attrsMap.entrySet()) {
                        var ta = new TransactionAttribute();
                        ta.attributeId = attr.getKey();
                        ta.value = attr.getValue();
                        attrs.add(ta);
                    }

                    if (t.isTransfer()) {
                        // transfer to transaction
                        toAccount = db.getAccount(t.toAccountId);

                        // two side of transfer is not in the same currency, keep foreign currency value
                        if (fromAccount.currency.id != toAccount.currency.id) {
                            if (t.fromAccountId == blotterAccountId) {
                                t.originalFromAmount = -t.toAmount;
                                t.originalCurrencyId = toAccount.currency.id;
                            }
                            else { // (t.toAccountId == blotterAccountId)
                                t.originalFromAmount = t.fromAmount;
                                t.originalCurrencyId = fromAccount.currency.id;
                            }
                        }

                        if (t.toAccountId == blotterAccountId) {
                            t.fromAccountId = blotterAccountId;
                            t.fromAmount = t.toAmount;
                            t.originalFromAmount *= -1;
                        }
                        t.toAccountId = 0;
                        t.toAmount = 0;
                    }
                    else {
                        // transaction to transfer

                        // if the transaction's account had transfer to other account,
                        // use the last used transfer target
                        if (t.fromAmount < 0 && fromAccount.lastAccountId != 0) {
                            toAccount = db.getAccount(fromAccount.lastAccountId);
                            if (toAccount != null) {
                                t.toAccountId = fromAccount.lastAccountId;
                            }
                        }
                        // (positive amount) look for accounts transferred to this account
                        // or (+/- amount) try to get a different account with same currency
                        if (toAccount == null) {
                            try (Cursor c = db.getAllActiveAccounts()) {
                                // positive amount - look for accounts previously transfer to this account
                                if (t.fromAmount > 0) {
                                    while (c.moveToNext()) {
                                        toAccount = EntityManager.loadFromCursor(c, Account.class);
                                        if (toAccount.lastAccountId == fromAccount.id) {
                                            t.toAccountId = toAccount.id;
                                            break;
                                        }
                                    }
                                    c.moveToFirst();
                                }
                                // negative amount / earlier block didn't found a suitable account
                                if (toAccount == null) {
                                    while (c.moveToNext()) {
                                        toAccount = EntityManager.loadFromCursor(c, Account.class);
                                        if (toAccount.id != fromAccount.id && toAccount.currency.id == fromAccount.currency.id) {
                                            t.toAccountId = toAccount.id;
                                            break;
                                        }
                                    }
                                }
                            }
                            // give up
                            if (toAccount == null) {
                                Toast.makeText(getContext(), R.string.no_suitable_account_for_transfer,
                                        Toast.LENGTH_SHORT).show();
                                return true;
                            }
                        }

                        // original entered foreign currency is same as transfer target
                        // use the value directly
                        if (t.originalCurrencyId == toAccount.currency.id) {
                            t.toAmount = -t.originalFromAmount;
                        }
                        else {
                            var rateProvider = db.getLatestRates();
                            var rate = rateProvider.getRate(fromAccount.currency, toAccount.currency);
                            if (rate != ExchangeRate.NA) {
                                t.toAmount = -(long) (t.fromAmount * rate.rate);
                            } else {
                                t.toAmount = -t.fromAmount;
                            }

                            t.toAmount = Utils.roundAmount(toAccount.currency, t.toAmount);
                        }

                        t.originalFromAmount = 0;
                        t.originalCurrencyId = 0;

                        if (t.fromAmount > 0) {
                            var tempAccountId = t.fromAccountId;
                            t.fromAccountId = t.toAccountId;
                            t.toAccountId = tempAccountId;

                            var tempAmount = t.toAmount;
                            t.toAmount = t.fromAmount;
                            t.fromAmount = tempAmount;
                        }

                        if (!MyPreferences.isShowPayeeInTransfers()) {
                            t.payeeId = 0;
                        }
                        if (!MyPreferences.isShowCategoryInTransferScreen()) {
                            t.categoryId = 0;
                        }
                    }
                    // delete then insert to properly update running balance
                    db.deleteTransaction(t.id);
                    t.id = -1;
                    db.insertOrUpdate(t, attrs);
                    recreateCursor();
                    return true;
            }
        }
        return false;
    }

    private void enterSubtotalMode(int position, long id) {
        subtotalMode = true;
        stopCalculatingTotals();
        updateBackCallback();
        toggleSubtotalItem(position, id);
    }

    private void exitSubtotalMode() {
        clearSubtotal();
        updateBackCallback();
        notifySubtotalItemsChanged();
        calculateTotals(WhereFilter.copyOf(blotterFilter));
    }

    private void clearSubtotal() {
        subtotalMode = false;
        subtotalItems.clear();
        subtotalRates = null;
    }

    private void toggleSubtotalItem(int position, long id) {
        // the list may have been reloaded while the popup menu was open
        if (getListView().getItemAtPosition(position) instanceof Cursor c
                && c.getLong(DatabaseHelper.BlotterColumns._id.ordinal()) == id) {
            String key = BlotterListAdapter.getRowKey(c);
            SubtotalItem item = readSubtotalItem(c);
            subtotalCurrencyId = item.currencyId();
            if (subtotalItems.remove(key) == null) {
                subtotalItems.put(key, item);
            }
        }
        notifySubtotalItemsChanged();
        showSubtotal();
    }

    private static SubtotalItem readSubtotalItem(Cursor c) {
        return new SubtotalItem(
                c.getLong(DatabaseHelper.BlotterColumns.from_account_currency_id.ordinal()),
                c.getLong(DatabaseHelper.BlotterColumns.from_amount.ordinal()));
    }

    private void notifySubtotalItemsChanged() {
        if (getListAdapter() instanceof BlotterListAdapter a) {
            a.notifyDataSetChanged();
        }
    }

    /**
     * Call after the list is reloaded: pick up edited amounts, and drop selected
     * transactions which are deleted or no longer match the filter.
     */
    protected void refreshSubtotal(Cursor cursor) {
        if (!subtotalMode) return;
        Set<String> missing = new HashSet<>(subtotalItems.keySet());
        cursor.moveToPosition(-1);
        while (!missing.isEmpty() && cursor.moveToNext()) {
            String key = BlotterListAdapter.getRowKey(cursor);
            if (missing.remove(key)) {
                subtotalItems.put(key, readSubtotalItem(cursor));
            }
        }
        subtotalItems.keySet().removeAll(missing);
        subtotalRates = null;
        showSubtotal();
    }

    private void showSubtotal() {
        Map<Long, Total> totals = new HashMap<>();
        for (SubtotalItem item : subtotalItems.values()) {
            totals.computeIfAbsent(item.currencyId(), currencyId -> new Total(CurrencyCache.getCurrency(currencyId)))
                    .balance += item.amount();
        }

        Utils u = new Utils(getContext());
        Total subtotal;
        if (totals.isEmpty()) {
            subtotal = new Total(CurrencyCache.getCurrency(subtotalCurrencyId));
        }
        else if (totals.size() == 1) {
            subtotal = totals.values().iterator().next();
        }
        else {
            // mixed currencies, convert to home currency like the blotter total does
            if (subtotalRates == null) {
                subtotalRates = db.getLatestRates();
            }
            subtotal = u.calculateTotalInCurrency(totals.values().toArray(new Total[0]),
                    subtotalRates, CurrencyCache.getHomeCurrency());
        }
        u.setTotal(totalText, subtotal);
    }

    private void updateBackCallback() {
        View view = getView();
        if (backCallback == null || view == null) return;
        View searchLayout = view.findViewById(R.id.search_text_frame);
        backCallback.setEnabled(subtotalMode
                || (searchLayout != null && searchLayout.getVisibility() == View.VISIBLE));
    }

    protected long duplicateTransactionKeepTime(long id) {
        return duplicateTransaction(id, 1, KeepTime.KEEP_TIME);
    }

    protected long duplicateTransactionKeepDateTime(long id) {
        return duplicateTransaction(id, 1, KeepTime.KEEP_DATE_TIME);
    }

    protected long duplicateTransaction(long id, int multiplier) {
        return duplicateTransaction(id, multiplier, KeepTime.NONE);
    }

    enum KeepTime {
        NONE,
        KEEP_TIME,
        KEEP_DATE_TIME,
    }

    protected long duplicateTransaction(long id, int multiplier, KeepTime keepTime) {
        long newId;
        String toastText;
        if (keepTime == KeepTime.KEEP_TIME) {
            newId = new BlotterOperations(getContext(), this, db, id).duplicateTransactionKeepTime();
            toastText = getString(R.string.duplicate_success_keep_time);
        }
        else if (keepTime == KeepTime.KEEP_DATE_TIME) {
            newId = new BlotterOperations(getContext(), this, db, id).duplicateTransactionKeepDateTime();
            toastText = getString(R.string.duplicate_success_keep_date_time);
        }
        else {
            newId = new BlotterOperations(getContext(), this, db, id).duplicateTransaction(multiplier);
            toastText = getString(R.string.duplicate_success);
        }
        if (multiplier > 1) {
            toastText = getString(R.string.duplicate_success_with_multiplier, multiplier);
        }
        Toast.makeText(getContext(), toastText, Toast.LENGTH_LONG).show();
        duplicatedTransactionId = newId;
        recreateCursor();
        AccountWidget.updateWidgets(getContext());
        return newId;
    }

    @Override
    protected void addItem() {
        if (showAllBlotterButtons) {
            addItem(NEW_TRANSACTION_REQUEST, TransactionActivity.class);
        } else {
            addButtonActionGrid.show(bAdd);
        }
    }

    protected void addItem(int requestId, Class<? extends AbstractTransactionActivity> clazz) {
        Intent intent = new Intent(getContext(), clazz);
        long accountId = blotterFilter.getAccountId();
        if (accountId != -1) {
            intent.putExtra(TransactionActivity.ACCOUNT_ID_EXTRA, accountId);
        }
        else {
            long budgetId = blotterFilter.getBudgetId();
            if (budgetId != -1) {
                Budget budget = db.load(Budget.class, budgetId);
                if (budget.account != null) {
                    intent.putExtra(TransactionActivity.ACCOUNT_ID_EXTRA, budget.account.id);
                }
            }
        }

        intent.putExtra(TransactionActivity.TEMPLATE_EXTRA, blotterFilter.getIsTemplate());
        startActivityForResult(intent, requestId);
    }

    @Override
    protected Cursor loadInBackground() {
        Log.d(TAG, "loadInBackground start");
        long t1 = System.nanoTime();

        Cursor c;
        blotterFilter.recalculatePeriod();
        WhereFilter blotterFilterCopy = WhereFilter.copyOf(blotterFilter);

        new Handler(Looper.getMainLooper()).post(()-> {
            emptyText.setVisibility(View.GONE);
            progressBar.setVisibility(View.VISIBLE);
            calculateTotals(blotterFilterCopy);
        });

        if (db == null) {
            db = new DatabaseAdapter(getActivity());
            db.open();
        }
        this.lastTxId = db.getLastTransactionId();
        this.lastDay = Calendar.getInstance().get(Calendar.DAY_OF_YEAR);
        long t2 = System.nanoTime();
        Log.d(TAG, "getLastTransactionId() = " + lastTxId + ", " + format("%,d", (t2 - t1)) + " ns");
        long accountId = blotterFilterCopy.getAccountId();
        if (accountId != -1) {
            c = withQueriedRunningBalance(db.getBlotterForAccount(blotterFilterCopy), blotterFilterCopy, true);
        } else {
            c = withQueriedRunningBalance(db.getBlotter(blotterFilterCopy), blotterFilterCopy, false);
        }

        Log.d(TAG, "loadInBackground: " + format("%,d", (System.nanoTime() - t1)) + " ns");
        return c;
    }

    /**
     * If this blotter is opened from a report, replaces account running balance with the one
     * calculated from the queried transactions. Otherwise returns the cursor as is.
     */
    protected Cursor withQueriedRunningBalance(Cursor cursor, WhereFilter filter, boolean transfersMirrored) {
        Bundle args = getArguments();
        if (args == null || !args.getBoolean(EXTRA_QUERIED_RUNNING_BALANCE, false)
                || !MyPreferences.isShowRunningBalance()) {
            return cursor;
        }
        boolean oldestFirst = filter.getSortOrder().contains(BlotterFilter.SORT_OLDER_TO_NEWER);
        return new QueriedRunningBalanceCursor(cursor, oldestFirst, transfersMirrored);
    }

    @Override
    protected ListAdapter createAdapter(Context context, Cursor cursor) {
        boolean isNewAdapter;
        long t1 = System.nanoTime();

        if (adapter == null) {
            isNewAdapter = true;
            long accountId = blotterFilter.getAccountId();
            if (accountId != -1) {
                adapter = new TransactionsListAdapter(context, db, cursor);
            } else {
                adapter = new BlotterListAdapter(context, db, cursor);
            }
            ((BlotterListAdapter) adapter).setSubtotalRows(subtotalItems.keySet());
        }
        else {
            isNewAdapter = false;
        }

        Application.getExecutor().execute(() -> {
            var activity = getActivity();
            if (activity == null) return;

            // at 2026-07-13, my database has ~33500 transactions and this takes ~200 ms
            // first getCount() actually calculates record count, subsequent calls are cached
            var count = cursor.getCount();

            activity.runOnUiThread(() -> {
                if (count == 0) {
                    emptyText.setVisibility(View.VISIBLE);
                }
                progressBar.setVisibility(View.GONE);
                Log.d(TAG, "createAdapter: " + format("%,d", System.nanoTime() - t1) + " ns");

                updatePeriodDisplay();

                if (isNewAdapter) {
                    setListAdapterKeepScrollState(adapter);
                }
                else {
                    var a = (BlotterListAdapter) adapter;
                    a.reloadPrefs(context);
                    Cursor old = a.swapCursor(cursor);
                    if (old != null && !old.isClosed()) {
                        Log.d(TAG, "createAdapter: closing old " + old);
                        old.close();
                    }
                }
                refreshSubtotal(cursor);
                notifySubtotalItemsChanged();

                long txId = -1;
                Bundle args = getArguments();
                if (args != null) {
                    txId = args.getLong(GO_TO_TRANSACTION, -1);
                    args.remove(GO_TO_TRANSACTION);
                }

                if (duplicatedTransactionId != -1) {
                    Log.d(TAG, "get duplicatedTransactionId = " + duplicatedTransactionId);
                //    txId = duplicatedTransactionId;
                    duplicatedTransactionId = -1;
                }

                if (txId != -1) {
                    ((BlotterListAdapter) adapter).setHighlightTransactionId(txId);
                    int pos = 0;
                    cursor.moveToFirst();
                    while (cursor.getLong(0) != txId && !cursor.isAfterLast()) {
                        cursor.moveToNext();
                        pos += 1;
                    }
                    setSelection(pos);
                }
            });
        });

        return null;
    }

    protected void updatePeriodDisplay() {
        DateTimeCriterion c = blotterFilter.getDateTime();
        if (c != null) {
            period.setVisibility(View.VISIBLE);
            period.setText(DateUtils.formatDateRange(getContext(), c.getLongValue1(), c.getLongValue2(),
                    DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH));
        }
        else {
            period.setText(R.string.no_filter);
            period.setVisibility(View.GONE);
        }
    }

    @Override
    public void onLoaderReset(@NonNull Loader<Cursor> loader) {
        if (adapter instanceof CursorAdapter cursorAdapter) {
            Cursor oldCursor = cursorAdapter.swapCursor(null);
            if (oldCursor != null && !oldCursor.isClosed()) {
                Log.d(TAG, "onLoaderReset: closing " + oldCursor);
                oldCursor.close();
            }
        }
    }

    @Override
    protected void deleteItem(View v, int position, final long id) {
        deleteTransaction(id);
    }

    private void deleteTransaction(long id) {
        new BlotterOperations(getContext(), this, db, id).deleteTransaction();
    }

    public void afterDeletingTransaction(long id) {
        recreateCursor();
        AccountWidget.updateWidgets(getContext());
    }

    @Override
    public void editItem(View v, int position, long id) {
        editTransaction(id);
    }

    private void editTransaction(long id) {
        new BlotterOperations(getContext(), this, db, id).editTransaction();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        Log.d(getClass().getSimpleName(), "onActivityResult requestCode=" + requestCode + " resultCode=" + resultCode);

        if (requestCode == FILTER_REQUEST) {
            if (resultCode == RESULT_FIRST_USER) {
                blotterFilter.clear();
            } else if (resultCode == RESULT_OK) {
                blotterFilter = WhereFilter.fromIntent(data);
            }
            saveFilter();
            applyFilter();
        } else if (resultCode == RESULT_OK && requestCode == NEW_TRANSACTION_FROM_TEMPLATE_REQUEST) {
            // do nothing - transaction is created in templacte list activity
        }
        if (resultCode == RESULT_OK || resultCode == RESULT_FIRST_USER) {
            Log.d(getClass().getSimpleName(), "RESULT_OK || RESULT_FIRST_USER");
        }
        recreateCursor();
    }

    private void saveFilter() {
        if (!mainBlotter) return;
        SharedPreferences preferences = getContext().getSharedPreferences(this.getClass().getName(), 0);
        blotterFilter.toSharedPreferences(preferences);
    }

    protected void applyFilter() {
        long accountId = blotterFilter.getAccountId();
        if (accountId != -1) {
            Account a = db.getAccount(accountId);
            bAdd.setVisibility(a != null && a.isActive ? View.VISIBLE : View.GONE);
            if (showAllBlotterButtons) {
                bTransfer.setVisibility(a != null && a.isActive ? View.VISIBLE : View.GONE);
            }
        }
        String title = blotterFilter.getTitle();
        if (title != null && !title.isEmpty()) {
            ActionBar actionBar = ((AppCompatActivity) getActivity()).getSupportActionBar();
            if (actionBar != null) {
                actionBar.setTitle(title);
                actionBar.setSubtitle(R.string.blotter);
            }
        }
        updateFilterImage();
    }

    protected void updateFilterImage() {
        FilterState.updateFilterColor(getContext(), blotterFilter, bFilter,
                isNavigationOnlyFilter(isAccountBlotter, blotterFilter));
    }

    /**
     * Whether everything in this filter came from navigation rather than from the user
     * picking it in the filter screen.
     *
     * Opening an account from the account list lands on a blotter that shows only that
     * account: the account criterion is part of "show me this account", not a filter the
     * user expressed. It lives in the same WhereFilter as real filters though, so
     * isEmpty() is false and the filter icon lights up the moment the screen opens —
     * claiming "what you see is not everything" before the user has done anything, which
     * also costs the icon its meaning when a filter really is applied. Adding any further
     * criterion (category, date, ...) makes it the user's intent again. Picking an account
     * from the transactions screen through the filter UI is intentional and unaffected.
     *
     * The test is on the filter's *contents*, not on "has the filter screen been opened":
     * in the account blotter the filter screen's clear button restores "just this account"
     * (see BlotterFilterActivity.bNoFilter), so a has-been-opened flag would leave the icon
     * lit after the user cleared everything. The account criterion also cannot be removed
     * there (its minus button is hidden), which is what makes "exactly one criterion, and
     * it is the account" a stable shape.
     */
    static boolean isNavigationOnlyFilter(boolean isAccountBlotter, WhereFilter filter) {
        return isAccountBlotter
                && filter.getAccountId() > 0
                && filter.criteriaCount() == 1;
    }

    @Override
    protected void onItemClick(View v, int position, long id) {
        if (subtotalMode) {
            toggleSubtotalItem(position, id);
        } else if (isQuickMenuEnabledForTransaction) {
            selectedId = id;
            transactionActionGrid.show(v);
        } else {
            showTransactionInfo(id);
        }
    }

    @Override
    protected void viewItem(View v, int position, long id) {
        showTransactionInfo(id);
    }

    private void showTransactionInfo(long id) {
        TransactionInfoDialog transactionInfoView = new TransactionInfoDialog(getContext(), db, inflater);
        transactionInfoView.show(getContext(), this, id);
    }

    @Override
    public void integrityCheck() {
        Log.d(TAG, "integrityCheck");
        new IntegrityCheckTask(this, true).execute(new IntegrityCheckRunningBalance(getContext()));
    }

    public boolean onBackPressed()
    {
        FrameLayout searchLayout = getView().findViewById(R.id.search_text_frame);
        if (searchLayout != null && searchLayout.getVisibility() == View.VISIBLE) {
            searchLayout.setVisibility(View.GONE);
            return true;
        } else {
            return false;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        Log.d(TAG, "onResume");
        updateBackCallback();
        if (lastTxId != BEFORE_INITIAL_LOAD) {
            Application.getExecutor().execute(() -> {
                long t1 = System.nanoTime();
                long currentLastTxId = db.getLastTransactionId();
                Log.d(TAG, "getLastTransactionId() = " + lastTxId + ", " + format("%,d", System.nanoTime() - t1) + " ns");
                long currentDay = Calendar.getInstance().get(Calendar.DAY_OF_YEAR);
                if (currentLastTxId != lastTxId || currentDay != lastDay) {
                    Log.d(TAG, "lastTxId " + lastTxId + " != " + currentLastTxId +
                            " || lastDay " + lastDay + " != " + currentDay + ", recreating cursor");
                    new Handler(Looper.getMainLooper()).post(this::recreateCursor);
                }
            });
        }

        if (PinProtection.isUnlocked()) {
            Log.d(this.getClass().getSimpleName(), "onResume isUnlocked, show list");
            getListView().setVisibility(View.VISIBLE);
        }
        else {
            // still locked, don't show account list balances
            Log.d(this.getClass().getSimpleName(), "onResume NOT isUnlocked, hide list");
            getListView().setVisibility(View.INVISIBLE);
        }
    }

    @Override
    public void onPause() {
        // don't intercept back button when another tab is showing
        if (backCallback != null) {
            backCallback.setEnabled(false);
        }
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        clearSubtotal();
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        stopCalculatingTotals();
        super.onDestroy();
    }
}
