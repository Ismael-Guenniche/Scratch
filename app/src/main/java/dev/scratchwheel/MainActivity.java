package dev.scratchwheel;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.TreeMap;

/**
 * Pantalla de inicio: todas las canciones, listas (una por carpeta) y favoritas, con una barra flotante
 * de la canción actual. Tocar la barra abre la vista de scratch.
 */
public class MainActivity extends Activity {
    private static final int REQ_TREE = 2;
    private static final int REQ_OPEN = 3;
    private static final int REQ_CSV = 4;
    private static final int REQ_WEB = 5;
    private static final int REQ_COVER = 6;
    private static final int REQ_LISTFOLDER = 7;
    private static final int TAB_ALL = 0;
    private static final int TAB_FAVS = 1;
    private static final int TAB_FOLDER = 2;
    private static final int TAB_LIST = 3;
    private static final int TAB_RECENT = 4;
    private static final int TAB_TOP = 5;
    private static final int TAB_ARTIST = 6;
    private static final int TAB_HOME = 7;
    private static final int TAB_ALBUM = 8;
    private static final int TAB_SMART = 9;
    /** Biblioteca: los 4 bloques (Listas, Artistas, Canciones y Favoritas). */
    private static final int TAB_LIB = 10;
    private int smartSel;
    /** Artista o álbum abierto en TAB_ARTIST / TAB_ALBUM (null = la lista de artistas o álbumes). */
    private String groupSel;
    /** Con TAB_ARTIST / TAB_ALBUM sin elegir: un grupo por fila (shown lleva una canción de muestra de cada uno). */
    private final ArrayList<Groups.Group> groups = new ArrayList<Groups.Group>();
    private String artistSel = "";

    private MiniBar mini;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Integer> shown = new ArrayList<Integer>();
    private Lucent th;
    private TextView status;
    private EditText search;
    private BaseAdapter adapter;
    private LinearLayout listHeader;
    private DotIconView listShuffle;
    private android.widget.ImageView listCover;
    private TextView listName;
    private TextView listCount;
    private String headerKey = "";
    private String coverTarget = "";
    private String folderTarget = "";
    /** Orden de la lista abierta: 0 el de la lista, 1 título, 2 artista, 3 álbum, 4 duración. */
    private int sortMode;
    private boolean sortDesc;
    private String sortFor = "";
    private LinearLayout chips;
    private LinearLayout empty;
    private ListView list;

    private int tab = TAB_HOME;
    private HomeView home;
    private int metaStamp;
    private String folderSel = "";
    private String listSel = "";
    private java.util.HashMap<String, Integer> uriIndex = new java.util.HashMap<String, Integer>();
    private int listVersion = -1;
    private DotIconView searchBtn;
    /** Abrir una lista concreta al llegar (desde Listas de Claude). */
    static final String EXTRA_LIST = "open_list";
    /** Qué abrir al volver al inicio (mismo código que los accesos del inicio: FAVS, LIST:…, SMART:k…). */
    static final String EXTRA_OPEN = "open_what";
    private DotTextView logo;
    private TextView pageTitle;
    private TextView beta;
    private View chipsBar;
    /** Barra de navegación de abajo: icono y texto de cada pestaña (Inicio, Biblioteca, Buscar, Ajustes). */
    private final DotIconView[] navIcon = new DotIconView[4];
    private final TextView[] navText = new TextView[4];
    private boolean searchOpen;
    private LinearLayout searchBox;
    private int tabBeforeSearch = TAB_HOME;
    /** Se entró por la pestaña Biblioteca: atrás desde una lista vuelve a sus bloques. */
    private boolean libRoot;
    private int shownTab = -1;

    // ------------------------------------------------------------------ selección en masa
    /** Seleccionando canciones (como en la galería: mantener pulsado y arrastrar). */
    private boolean selecting;
    private final java.util.LinkedHashSet<Integer> sel = new java.util.LinkedHashSet<Integer>();
    private LinearLayout selBar;
    private TextView selCount;
    private TextView selRemove;
    private boolean dragSel;
    private int dragAnchor;
    private boolean dragValue;
    private java.util.Set<Integer> dragBase;
    private float dragY;
    private final Runnable autoScroll = new Runnable() {
        @Override
        public void run() {
            if (!dragSel) {
                return;
            }
            int edge = dp(72);
            int h = list.getHeight() - list.getPaddingBottom();
            int dy = 0;
            if (dragY < edge) {
                dy = -(int) ((edge - dragY) / 3) - 4;
            } else if (dragY > h - edge) {
                dy = (int) ((dragY - (h - edge)) / 3) + 4;
            }
            if (dy != 0) {
                list.scrollListBy(dy);
                dragTo(dragY);
            }
            ui.postDelayed(this, 16);
        }
    };
    private View lib;
    private TextView[] libCounts;
    private final Runnable searchLater = new Runnable() {
        @Override
        public void run() {
            refilter();
        }
    };
    private String[] folderOf = new String[0];
    private int folderStamp = -1;
    private String chipKey = "";

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onChanged() {
            refilter();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (OnboardingActivity.needed(this)) {
            // primer inicio (o política nueva): bienvenida antes de nada
            startActivity(new Intent(this, OnboardingActivity.class));
            finish();
            return;
        }
        th = Lucent.load(this);
        th.apply(this);
        Player.I.init(this);
        setContentView(buildUi());
        handleSpotifyIntent(getIntent());
        handleGoto(getIntent());
        handleIncoming(getIntent());
        backCallback();
        if (Lucent.prefs(this).getBoolean("pick_pending", false)) {
            Lucent.prefs(this).edit().putBoolean("pick_pending", false).apply();
            pickFolder();
        }
    }

    /** Con targetSdk 36 el sistema ya no llama a onBackPressed: se registra el gesto atrás a mano. */
    private void backCallback() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    new android.window.OnBackInvokedCallback() {
                        @Override
                        public void onBackInvoked() {
                            onBackPressed();
                        }
                    });
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleSpotifyIntent(intent);
        handleGoto(intent);
        handleIncoming(intent);
    }

    // ------------------------------------------------------- sincronizar Spotify

    /** Elige cómo traer las listas: con tu cuenta (API oficial) o desde un archivo CSV/M3U. */
    private void chooseImportMethod() {
        new DotDialog(this, th).title(Tr.t("IMPORTAR DE SPOTIFY"))
                .message(Tr.t("Elige cómo traer tus listas. Después se emparejan con tus archivos."))
                .options(new String[] {Tr.t("CON MI CUENTA · API OFICIAL (PREMIUM)"),
                        Tr.t("SIN PREMIUM · SESIÓN WEB (EXPERIMENTAL)"),
                        Tr.t("DESDE ARCHIVO · CSV O M3U")}, new DotMenu.Picked() {
                    @Override
                    public void onPick(int w) {
                        if (w == 0) {
                            SpotifyApi.setWebToken(null);
                            spotifySync();
                        } else if (w == 1) {
                            startActivityForResult(new Intent(MainActivity.this, SpotifyWebActivity.class), REQ_WEB);
                        } else {
                            pickListFiles();
                        }
                    }
                }).button(Tr.t("CANCELAR"), Lucent.GLASS, null).show();
    }

    /** Elige uno o varios archivos de lista (CSV o M3U) para emparejarlos con tu biblioteca. */
    private void pickListFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_CSV);
    }

    private void handleSpotifyIntent(Intent in) {
        final Uri d = in == null ? null : in.getData();
        if (!Flavor.PERSONAL || d == null || !"scratchwheel".equals(d.getScheme())) {
            return;
        }
        in.setData(null);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                try {
                    SpotifyApi.finishLogin(MainActivity.this, d);
                } catch (Exception e) {
                    err = String.valueOf(e.getMessage());
                }
                final String fe = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fe != null) {
                            Toast.makeText(MainActivity.this, fe, Toast.LENGTH_LONG).show();
                        } else {
                            spotifySync();
                        }
                    }
                });
            }
        }, "spotify-login").start();
    }

    private void spotifySync() {
        if (SpotifyApi.clientId(this).length() == 0) {
            final DotDialog dd = new DotDialog(this, th).title("SPOTIFY · CLIENT ID")
                    .message("1) developer.spotify.com/dashboard → Create app.\n"
                            + "2) Redirect URI: " + SpotifyApi.REDIRECT + "\n"
                            + Tr.t("3) En User Management añade tu email.\n")
                            + Tr.t("4) Pega aquí el Client ID."));
            final EditText et = dd.input("Client ID");
            dd.button(Tr.t("CANCELAR"), Lucent.GLASS, null);
            dd.button(Tr.t("GUARDAR"), Lucent.ACCENT, new Runnable() {
                @Override
                public void run() {
                    if (et.getText().toString().trim().length() > 0) {
                        SpotifyApi.setClientId(MainActivity.this, et.getText().toString());
                        spotifySync();
                    }
                }
            });
            dd.show();
            return;
        }
        if (!SpotifyApi.loggedIn(this)) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(SpotifyApi.loginUrl(this))));
            } catch (Exception e) {
                Toast.makeText(this, Tr.t("No se pudo abrir el navegador"), Toast.LENGTH_LONG).show();
            }
            return;
        }
        fetchPlaylistsDialog();
    }

    private void fetchPlaylistsDialog() {
        Toast.makeText(this, Tr.t("Leyendo tus listas…"), Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.util.List<SpotifyApi.Pl> pls = null;
                String err = null;
                try {
                    pls = SpotifyApi.playlists(MainActivity.this);
                } catch (Exception e) {
                    err = String.valueOf(e.getMessage());
                }
                final java.util.List<SpotifyApi.Pl> fp = pls;
                final String fe = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fe != null) {
                            Toast.makeText(MainActivity.this, fe, Toast.LENGTH_LONG).show();
                        } else {
                            choosePlaylists(fp);
                        }
                    }
                });
            }
        }, "spotify-lists").start();
    }

    private void choosePlaylists(final java.util.List<SpotifyApi.Pl> pls) {
        if (pls.isEmpty()) {
            Toast.makeText(this, Tr.t("No hay listas"), Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[pls.size()];
        final boolean[] on = new boolean[pls.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = pls.get(i).name;
        }
        new DotDialog(this, th).title(Tr.t("ELIGE LISTAS")).multi(names, on)
                .button(Tr.t("CERRAR SESIÓN"), Lucent.GLASS, new Runnable() {
                    @Override
                    public void run() {
                        SpotifyApi.logout(MainActivity.this);
                    }
                })
                .button(Tr.t("CANCELAR"), Lucent.GLASS, null)
                .button(Tr.t("IMPORTAR"), Lucent.ACCENT, new Runnable() {
                    @Override
                    public void run() {
                        ArrayList<SpotifyApi.Pl> sel = new ArrayList<SpotifyApi.Pl>();
                        for (int i = 0; i < on.length; i++) {
                            if (on[i]) {
                                sel.add(pls.get(i));
                            }
                        }
                        importFromSpotify(sel);
                    }
                }).show();
    }

    private void importFromSpotify(final ArrayList<SpotifyApi.Pl> sel) {
        if (sel.isEmpty()) {
            return;
        }
        Toast.makeText(this, Tr.t("Importando…"), Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder report = new StringBuilder();
                final StringBuilder missingAll = new StringBuilder();
                final ArrayList<SpotifyImport.Row> missingRows = new ArrayList<SpotifyImport.Row>();
                java.util.List<SpotifyImport.Cand> local = Imports.cands(Player.I.tracks);
                for (SpotifyApi.Pl pl : sel) {
                    try {
                        java.util.List<SpotifyImport.Row> rows = SpotifyApi.items(MainActivity.this, pl.id);
                        if (rows.isEmpty()) {
                            report.append(pl.name).append(Tr.t(": sin acceso a sus canciones (¿no es tuya?)\n"));
                            continue;
                        }
                        Imports.save(MainActivity.this, pl.name, rows);
                        SpotifyImport.Result r = SpotifyImport.match(rows, local);
                        missingRows.addAll(r.missing);
                        ArrayList<String> uu = new ArrayList<String>();
                        for (int i : r.matched) {
                            uu.add(Player.I.tracks.get(i).uri.toString());
                        }
                        if (!uu.isEmpty()) {
                            Playlists.I.create(pl.name);
                            Playlists.I.add(pl.name, uu);
                        }
                        report.append(pl.name).append(": ").append(r.matched.size()).append(Tr.t(" de "))
                                .append(r.total).append("\n");
                        for (SpotifyImport.Row m : r.missing) {
                            missingAll.append(m).append('\n');
                        }
                    } catch (Exception e) {
                        report.append(pl.name).append(": ").append(e.getMessage()).append("\n");
                    }
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        showImportResult(report.toString(), missingAll.toString(), missingRows);
                    }
                });
            }
        }, "spotify-import").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (th.myStamp != Lucent.stamp) {
            recreate();
            return;
        }
        Player.I.addListener(listener);
        refilter();
        mini.start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        Player.I.removeListener(listener);
        if (mini != null) {
            mini.stop();
        }
    }

    private int dp(float v) {
        return th.dp(v);
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        Lucent.insets(root, dp(14), dp(8), dp(14), dp(10));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        // Lab: el logo de puntos solo en el inicio; en las demás pestañas, el nombre de la sección en grande
        logo = new DotTextView(this, 3.2f, th);
        logo.setText("SCRATCH");
        logo.setPadding(dp(8), 0, 0, 0);
        head.addView(logo, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        pageTitle = text("", 28, th.ink, th.semi);
        pageTitle.setSingleLine(true);
        pageTitle.setEllipsize(TextUtils.TruncateAt.END);
        pageTitle.setPadding(dp(8), 0, 0, 0);
        pageTitle.setVisibility(View.GONE);
        head.addView(pageTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        // «0.76-personal» no cabe junto al título: se queda en «0.76·P»
        if (ver != null && ver.endsWith("-personal")) {
            ver = ver.substring(0, ver.length() - "-personal".length()) + "·P";
        }
        if (ver != null && ver.endsWith("-lab")) {
            ver = "lab " + ver.substring(0, ver.length() - "-lab".length());
        }
        beta = text(ver == null ? "" : ver, 12, th.accent, th.medium);
        beta.setSingleLine(true);
        beta.setLetterSpacing(0.1f);
        beta.setPadding(dp(10), dp(14), 0, 0);
        head.addView(beta, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        searchBtn = new DotIconView(this, th);
        searchBtn.set(DotIcons.SEARCH, th.ink);
        searchBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSearch();
            }
        });
        // Lab: la búsqueda está en la barra de abajo
        searchBtn.setVisibility(View.GONE);
        head.addView(searchBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        DotIconView headQueue = new DotIconView(this, th);
        headQueue.set(DotIcons.QUEUE, th.ink);
        headQueue.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, QueueActivity.class));
            }
        });
        head.addView(headQueue, new LinearLayout.LayoutParams(dp(48), dp(48)));
        final DotIconView menu = new DotIconView(this, th);
        menu.set(DotIcons.MENU, th.ink);
        menu.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMainMenu(menu);
            }
        });
        head.addView(menu, new LinearLayout.LayoutParams(dp(48), dp(48)));
        col.addView(head);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(2), dp(6), dp(2), dp(6));
        hs.addView(chips);
        chipsBar = hs;
        col.addView(hs);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        // Lab: sin tarjeta alrededor de la lista; el contenido va directamente sobre el fondo
        panel.setPadding(dp(4), dp(4), dp(4), dp(0));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        panelLp.topMargin = dp(6);

        status = text("", 13, th.ink2, th.regular);
        panel.addView(status);

        search = new EditText(this);
        search.setHint(Tr.t("Buscar canción, artista, álbum o carpeta"));
        search.setHintTextColor(th.ink2);
        search.setTextColor(th.ink);
        search.setTextSize(16);
        search.setTypeface(th.regular);
        search.setSingleLine(true);
        search.setBackgroundColor(0);
        search.setPadding(dp(10), dp(14), dp(8), dp(14));
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        // Buscar: caja bien visible (borde de acento) con la lupa; el teclado no sale solo, se abre al tocarla
        searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(th.glass);
        sbg.setCornerRadius(dp(18));
        sbg.setStroke(dp(2), th.accent);
        searchBox.setBackground(sbg);
        searchBox.setPadding(dp(14), 0, dp(6), 0);
        searchBox.setVisibility(View.GONE);
        DotIconView sIcon = new DotIconView(this, th);
        sIcon.set(DotIcons.SEARCH, th.accent);
        sIcon.setClickable(false);
        searchBox.addView(sIcon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        searchBox.addView(search, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final DotIconView sClear = new DotIconView(this, th);
        sClear.set(DotIcons.CLOSE, th.ink2);
        sClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                search.setText("");
            }
        });
        searchBox.addView(sClear, new LinearLayout.LayoutParams(dp(40), dp(40)));
        searchBox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showKeyboard();
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                // espera un poco mientras se teclea para no buscar en cada letra
                search.removeCallbacks(searchLater);
                search.postDelayed(searchLater, s.length() == 0 ? 0 : 120);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        LinearLayout.LayoutParams sbl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbl.topMargin = dp(6);
        sbl.bottomMargin = dp(10);
        panel.addView(searchBox, sbl);

        listHeader = new LinearLayout(this);
        listHeader.setOrientation(LinearLayout.VERTICAL);
        listHeader.setPadding(0, dp(8), 0, dp(10));
        listHeader.setVisibility(View.GONE);
        LinearLayout lhTop = new LinearLayout(this);
        lhTop.setOrientation(LinearLayout.HORIZONTAL);
        lhTop.setGravity(Gravity.CENTER_VERTICAL);
        listCover = CoverCache.view(this, 14);
        lhTop.addView(listCover, new LinearLayout.LayoutParams(dp(76), dp(76)));
        LinearLayout lhText = new LinearLayout(this);
        lhText.setOrientation(LinearLayout.VERTICAL);
        lhText.setPadding(dp(14), 0, dp(8), 0);
        listName = text("", 18, th.ink, th.semi);
        listName.setMaxLines(2);
        listName.setEllipsize(TextUtils.TruncateAt.END);
        listCount = text("", 11, th.ink2, th.mono);
        listCount.setPadding(0, dp(4), 0, 0);
        lhText.addView(listName);
        lhText.addView(listCount);
        lhTop.addView(lhText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        listHeader.addView(lhTop);

        LinearLayout lhBtns = new LinearLayout(this);
        lhBtns.setOrientation(LinearLayout.HORIZONTAL);
        lhBtns.setGravity(Gravity.CENTER_VERTICAL);
        lhBtns.setPadding(0, dp(12), 0, 0);
        DotIconView listPlay = new DotIconView(this, th).ghost(false);
        listPlay.set(DotIcons.PLAY, th.accent);
        listPlay.setBackground(pill(true));
        listPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playWholeList();
            }
        });
        lhBtns.addView(listPlay, cell());
        listShuffle = new DotIconView(this, th);
        listShuffle.set(DotIcons.SHUFFLE, th.ink);
        listShuffle.setBackground(pill(false));
        listShuffle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.I.setShuffle(!Player.I.isShuffle());
                listShuffle.set(DotIcons.SHUFFLE, Player.I.isShuffle() ? th.accent : th.ink);
            }
        });
        lhBtns.addView(listShuffle, cell());
        TextView sortChip = th.chip(this, Tr.t("ORDEN"), false, 4);
        sortChip.setGravity(Gravity.CENTER);
        lhBtns.addView(sortChip, cell());
        sortChip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSortMenu(v);
            }
        });
        TextView editChip = th.chip(this, Tr.t("EDITAR"), false, 4);
        editChip.setGravity(Gravity.CENTER);
        lhBtns.addView(editChip, cell());
        listHeader.addView(lhBtns);
        View.OnClickListener editList = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Playlists.I.find(listSel) != null) {
                    showListMenu(v, listSel);
                }
            }
        };
        editChip.setOnClickListener(editList);
        listCover.setOnClickListener(editList);
        panel.addView(listHeader);

        home = new HomeView(this, th, new HomeView.Host() {
            @Override
            public void play(List<Integer> idxs, int pos) {
                Player.I.playFrom(new ArrayList<Integer>(idxs), pos);
            }

            @Override
            public void open(String what) {
                openFromHome(what);
            }
        });
        panel.addView(home, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        lib = buildLibrary();
        panel.addView(lib, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        list = new ListView(this);
        list.setDivider(new ColorDrawable(th.ghost));
        list.setDividerHeight(1);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, dp(190));
        list.setVerticalScrollBarEnabled(false);
        list.setFastScrollEnabled(true);
        list.setFastScrollAlwaysVisible(false);
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int pos) {
                return shown.get(pos);
            }

            @Override
            public long getItemId(int pos) {
                return shown.get(pos);
            }

            @Override
            public View getView(int pos, View convert, ViewGroup parent) {
                LinearLayout row;
                if (convert instanceof LinearLayout && ((LinearLayout) convert).getChildCount() == 4
                        && ((LinearLayout) convert).getChildAt(0) instanceof android.widget.ImageView) {
                    row = (LinearLayout) convert;
                } else {
                    row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(8), dp(20), dp(8));
                    row.addView(CoverCache.view(MainActivity.this, 8), new LinearLayout.LayoutParams(dp(54), dp(54)));
                    LinearLayout tx = new LinearLayout(MainActivity.this);
                    tx.setOrientation(LinearLayout.VERTICAL);
                    tx.setPadding(dp(12), 0, 0, 0);
                    TextView n = text("", 14, th.ink, th.regular);
                    n.setSingleLine(true);
                    n.setEllipsize(TextUtils.TruncateAt.END);
                    TextView s = text("", 11, th.ink2, th.mono);
                    s.setSingleLine(true);
                    s.setEllipsize(TextUtils.TruncateAt.END);
                    tx.addView(n);
                    tx.addView(s);
                    row.addView(tx, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    TextView num = text("", 11, th.ink2, th.mono);
                    num.setGravity(Gravity.END);
                    num.setPadding(dp(8), 0, 0, 0);
                    row.addView(num, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    // ⋮: el menú de la canción (mantener pulsado ahora selecciona, como en la galería)
                    DotIconView more = new DotIconView(MainActivity.this, th);
                    more.set(DotIcons.MORE, th.ink2);
                    more.setFocusable(false);
                    row.addView(more, new LinearLayout.LayoutParams(dp(40), dp(40)));
                }
                DotIconView more = (DotIconView) row.getChildAt(3);
                if (groupList() && pos < groups.size()) {
                    Groups.Group g = groups.get(pos);
                    Player.Track gt = Player.I.tracks.get(g.tracks.get(0));
                    CoverCache.into(MainActivity.this, (android.widget.ImageView) row.getChildAt(0), gt.uri);
                    LinearLayout gtx = (LinearLayout) row.getChildAt(1);
                    TextView gn = (TextView) gtx.getChildAt(0);
                    TextView gs = (TextView) gtx.getChildAt(1);
                    gn.setText(groupName(g));
                    gn.setTypeface(th.regular);
                    String sub;
                    if (tab == TAB_ALBUM) {
                        sub = "*".equals(g.sub) ? Tr.t("VARIOS ARTISTAS") : g.sub;
                    } else {
                        int na = Integer.parseInt(g.sub);
                        sub = na == 0 ? "" : na + (na == 1 ? Tr.t(" ÁLBUM") : Tr.t(" ÁLBUMES"));
                    }
                    gs.setText(sub);
                    gs.setVisibility(sub.length() == 0 ? View.GONE : View.VISIBLE);
                    ((TextView) row.getChildAt(2)).setText(String.valueOf(g.tracks.size()));
                    more.setVisibility(View.GONE);
                    row.setBackgroundColor(0);
                    return row;
                }
                final int idx = shown.get(pos);
                boolean on = selecting && sel.contains(idx);
                TextView numV = (TextView) row.getChildAt(2);
                numV.setText(selecting ? (on ? "✓" : "○") : String.valueOf(pos + 1));
                numV.setTextColor(on ? th.accent : th.ink2);
                numV.setTextSize(selecting ? 16 : 11);
                row.setBackgroundColor(on ? Lucent.withAlpha(th.accent, 0.16f) : 0);
                more.setVisibility(selecting ? View.GONE : View.VISIBLE);
                more.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showTrackMenu(v, idx);
                    }
                });
                Player.Track t = Player.I.tracks.get(idx);
                CoverCache.into(MainActivity.this, (android.widget.ImageView) row.getChildAt(0), t.uri);
                LinearLayout tx = (LinearLayout) row.getChildAt(1);
                TextView n = (TextView) tx.getChildAt(0);
                TextView s = (TextView) tx.getChildAt(1);
                boolean cur = idx == Player.I.index();
                n.setText(cur ? "●  " + t.display() : t.display());
                n.setTypeface(cur ? th.semi : th.regular);
                String f = t.artist.length() > 0 ? t.artist
                        + (t.album.length() > 0 ? "  ·  " + t.album : "")
                        : (tab == TAB_FOLDER ? "" : folderLabel(idx));
                s.setText(f);
                s.setVisibility(f.length() == 0 ? View.GONE : View.VISIBLE);
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                if (groupList()) {
                    if (pos < groups.size()) {
                        String gk = groups.get(pos).key;
                        // artistas y álbumes con nombre: su página propia (ArtistActivity / AlbumActivity)
                        if (gk.length() > 0) {
                            if (tab == TAB_ALBUM) {
                                MusicScreen.openAlbum(MainActivity.this, gk);
                            } else {
                                MusicScreen.openArtist(MainActivity.this, gk);
                            }
                            return;
                        }
                        groupSel = gk;
                        if (searchOpen) {
                            toggleSearch();
                        }
                        refilter();
                        list.setSelection(0);
                    }
                    return;
                }
                if (selecting) {
                    toggleSel(shown.get(pos));
                    return;
                }
                playAt(pos);
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int pos, long id) {
                if (groupList()) {
                    // mantener pulsado un artista o álbum: reproducirlo entero
                    if (pos < groups.size()) {
                        Player.I.playFrom(new ArrayList<Integer>(groups.get(pos).tracks), 0);
                    }
                    return true;
                }
                startDragSelect(pos);
                return true;
            }
        });
        list.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                return dragTouch(e);
            }
        });
        selBar = buildSelBar();
        panel.addView(selBar);
        panel.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        empty = new LinearLayout(this);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        DotTextView et = new DotTextView(this, 2.2f, th);
        et.setText(Tr.t("SIN MÚSICA"));
        empty.addView(et);
        TextView msg = text(Tr.t("Elige la carpeta donde tienes tus canciones y listas."), 13, th.ink2, th.regular);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(dp(20), dp(14), dp(20), dp(14));
        empty.addView(msg);
        Button pick = new Button(this);
        pick.setText(Tr.t("ELEGIR CARPETA"));
        th.style(pick, Lucent.ACCENT);
        pick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFolder();
            }
        });
        empty.addView(pick, new LinearLayout.LayoutParams(dp(220), dp(52)));
        panel.addView(empty, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        col.addView(panel, panelLp);

        root.addView(buildDock(), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        return root;
    }

    /**
     * Lab: una sola pieza abajo, al alcance del pulgar: lo que suena y, debajo, la navegación (Inicio, Biblioteca,
     * Buscar, Ajustes).
     */
    private View buildDock() {
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Lucent.withAlpha(th.solid, 0.97f));
        bg.setCornerRadius(dp(28));
        bg.setStroke(dp(1), th.glassLine);
        dock.setBackground(bg);
        dock.setElevation(dp(8));
        View bar = buildBar();
        bar.setBackground(null);
        bar.setElevation(0);
        dock.addView(bar);
        View sep = new View(this);
        sep.setBackgroundColor(th.ghost);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        sl.leftMargin = dp(16);
        sl.rightMargin = dp(16);
        dock.addView(sep, sl);
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(dp(6), dp(2), dp(6), dp(6));
        String[] names = {Tr.t("Inicio"), Tr.t("Biblioteca"), Tr.t("Buscar"), Tr.t("Ajustes")};
        String[][] icons = {DotIcons.HOME, DotIcons.LIBRARY, DotIcons.SEARCH, DotIcons.GEAR};
        for (int i = 0; i < 4; i++) {
            final int which = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            DotIconView ic = new DotIconView(this, th);
            ic.set(icons[i], th.ink2);
            ic.setClickable(false);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(26), dp(26));
            il.gravity = Gravity.CENTER_HORIZONTAL;
            item.addView(ic, il);
            TextView t = text(names[i], 12, th.ink2, th.medium);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(3), 0, 0);
            item.addView(t, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    nav(which);
                }
            });
            navIcon[i] = ic;
            navText[i] = t;
            nav.addView(item, new LinearLayout.LayoutParams(0, dp(60), 1f));
        }
        dock.addView(nav);
        return dock;
    }

    /** Pulsar una pestaña de la barra de abajo. */
    private void nav(int which) {
        if (which == 3) {
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        if (which == 2) {
            if (!searchOpen) {
                toggleSearch();
            }
            return;
        }
        if (searchOpen) {
            toggleSearch();
        }
        libRoot = which == 1;
        tab = which == 0 ? TAB_HOME : TAB_LIB;
        groupSel = null;
        refilter();
    }

    /** Cabecera, chips y barra de abajo según la pestaña. */
    private void updateChrome() {
        if (logo == null) {
            return;
        }
        boolean isHome = tab == TAB_HOME && !searchOpen;
        logo.setVisibility(isHome ? View.VISIBLE : View.GONE);
        beta.setVisibility(isHome ? View.VISIBLE : View.GONE);
        pageTitle.setVisibility(isHome ? View.GONE : View.VISIBLE);
        pageTitle.setText(searchOpen ? Tr.t("Buscar") : Tr.t("Biblioteca"));
        chipsBar.setVisibility(isHome || searchOpen || tab == TAB_LIB || selecting ? View.GONE : View.VISIBLE);
        int sel = searchOpen ? 2 : (tab == TAB_HOME ? 0 : 1);
        for (int i = 0; i < 4; i++) {
            if (navIcon[i] != null) {
                navIcon[i].set(navIcon[i].pattern(), i == sel ? th.accent : th.ink2);
                navText[i].setTextColor(i == sel ? th.ink : th.ink2);
            }
        }
    }

    /** Barra con la canción actual (la misma que en artistas, álbumes y canciones). */
    private View buildBar() {
        mini = new MiniBar(this, th);
        return mini.view;
    }

    /** Fondo redondeado para los botones de la cabecera de lista. */
    private android.graphics.drawable.Drawable pill(boolean accent) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(accent ? Lucent.withAlpha(th.accent, 0.16f) : th.glass);
        g.setStroke(dp(1), accent ? th.accent : th.glassLine);
        return g;
    }

    /** Celda de ancho igual para la fila de botones de lista. */
    private LinearLayout.LayoutParams cell() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        return lp;
    }

    @Override
    public void onBackPressed() {
        if (selecting) {
            endSelect();
            return;
        }
        if (searchOpen) {
            toggleSearch();
        } else if ((tab == TAB_ARTIST || tab == TAB_ALBUM) && groupSel != null) {
            groupSel = null;
            refilter();
        } else if (tab != TAB_HOME && tab != TAB_LIB && libRoot) {
            tab = TAB_LIB;
            refilter();
        } else if (tab != TAB_HOME) {
            tab = TAB_HOME;
            libRoot = false;
            refilter();
        } else {
            super.onBackPressed();
        }
    }

    /** Accesos de la pantalla de inicio. */
    private void openFromHome(String what) {
        final Player p = Player.I;
        if (what.equals("NOW")) {
            startActivity(new Intent(this, ScratchActivity.class));
            return;
        }
        if (what.equals("STATS")) {
            startActivity(new Intent(this, StatsActivity.class));
            return;
        }
        if (what.equals("SETTINGS")) {
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        if (what.equals("ALL")) {
            tab = TAB_ALL;
        } else if (what.equals("FAVS")) {
            tab = TAB_FAVS;
        } else if (what.equals("RECENT")) {
            tab = TAB_RECENT;
        } else if (what.equals("TOP")) {
            tab = TAB_TOP;
        } else if (what.equals("ARTISTS")) {
            startActivity(new Intent(this, ArtistsActivity.class));
            return;
        } else if (what.equals("ALBUMS")) {
            MusicScreen.openSongs(this, SongsActivity.TAB_ALBUMS, null);
            return;
        } else if (what.equals("CLAUDE")) {
            startActivity(new Intent(this, ClaudeListsActivity.class));
            return;
        } else if (what.equals("SINGLES")) {
            MusicScreen.openSongs(this, SongsActivity.TAB_SINGLES, null);
            return;
        } else if (what.startsWith("ARTIST:")) {
            MusicScreen.openArtist(this, what.substring(7));
            return;
        } else if (what.startsWith("ALBUM:")) {
            MusicScreen.openAlbum(this, what.substring(6));
            return;
        } else if (what.equals("SMART")) {
            String[] names = new String[SmartLists.COUNT];
            for (int k = 0; k < names.length; k++) {
                names[k] = "✦ " + Tr.t(SmartLists.name(k));
            }
            new DotDialog(this, th).title(Tr.t("LISTAS INTELIGENTES"))
                    .options(names, new DotMenu.Picked() {
                        @Override
                        public void onPick(int k) {
                            tab = TAB_SMART;
                            smartSel = k;
                            refilter();
                        }
                    }).button(Tr.t("CANCELAR"), Lucent.GLASS, null).show();
            return;
        } else if (what.startsWith("SMART:")) {
            tab = TAB_SMART;
            smartSel = Integer.parseInt(what.substring(6));
        } else if (what.startsWith("LIST:")) {
            tab = TAB_LIST;
            listSel = what.substring(5);
        } else if (what.equals("SHUFFLE")) {
            if (p.tracks.isEmpty()) {
                return;
            }
            ArrayList<Integer> all = new ArrayList<Integer>();
            for (int i = 0; i < p.tracks.size(); i++) {
                all.add(i);
            }
            p.setShuffle(true);
            p.playFrom(all, new java.util.Random().nextInt(all.size()));
            return;
        } else if (what.equals("MISSING")) {
            showMissing(Imports.missing(this, p.tracks));
            return;
        } else if (what.equals("FOLDERS")) {
            TreeMap<String, Integer> fs = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
            for (String f : folderOf) {
                Integer n = fs.get(f);
                fs.put(f, n == null ? 1 : n + 1);
            }
            final ArrayList<String> keys = new ArrayList<String>(fs.keySet());
            String[] labels = new String[keys.size()];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = (keys.get(i).length() == 0 ? Tr.t("RAÍZ") : keys.get(i).toUpperCase(Locale.ROOT))
                        + "  " + fs.get(keys.get(i));
            }
            new DotDialog(this, th).title(Tr.t("CARPETAS")).options(labels, new DotMenu.Picked() {
                @Override
                public void onPick(int id) {
                    tab = TAB_FOLDER;
                    folderSel = keys.get(id);
                    refilter();
                }
            }).button(Tr.t("CERRAR"), Lucent.GLASS, null).show();
            return;
        }
        refilter();
    }

    private void toggleSearch() {
        searchOpen = !searchOpen;
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE);
        if (searchOpen) {
            // Buscar es también la lista de todas las canciones: no abre el teclado de golpe
            tabBeforeSearch = tab;
            tab = TAB_ALL;
            searchBox.setVisibility(View.VISIBLE);
            search.clearFocus();
            refilter();
        } else {
            search.setText("");
            search.clearFocus();
            searchBox.setVisibility(View.GONE);
            imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
            tab = tabBeforeSearch;
            refilter();
        }
        searchBtn.set(searchOpen ? DotIcons.CLOSE : DotIcons.SEARCH, searchOpen ? th.accent : th.ink);
        updateChrome();
    }

    private void showKeyboard() {
        search.requestFocus();
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                getSystemService(INPUT_METHOD_SERVICE);
        imm.showSoftInput(search, 0);
    }

    private LinearLayout buildSelBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setVisibility(View.GONE);
        bar.setPadding(dp(4), dp(2), dp(4), dp(10));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        DotIconView close = new DotIconView(this, th);
        close.set(DotIcons.CLOSE, th.ink);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                endSelect();
            }
        });
        top.addView(close, new LinearLayout.LayoutParams(dp(40), dp(40)));
        selCount = text("", 18, th.ink, th.semi);
        selCount.setPadding(dp(8), 0, 0, 0);
        top.addView(selCount, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView all = selChip(Tr.t("Todas"), false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean every = sel.size() == shown.size();
                sel.clear();
                if (!every) {
                    sel.addAll(shown);
                }
                updateSel();
            }
        });
        top.addView(all, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)));
        bar.addView(top);
        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.HORIZONTAL);
        acts.setPadding(0, dp(8), 0, 0);
        final TextView toList = selChip("+ " + Tr.t("A una lista"), true, null);
        toList.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sel.isEmpty()) {
                    return;
                }
                PlaylistUi.pick(MainActivity.this, th, toList, selUris(), new Runnable() {
                    @Override
                    public void run() {
                        endSelect();
                    }
                });
            }
        });
        acts.addView(toList, selLp());
        TextView toQueue = selChip(Tr.t("A tu cola"), false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sel.isEmpty()) {
                    return;
                }
                Player.I.addAllToQueue(new ArrayList<Integer>(sel));
                endSelect();
            }
        });
        acts.addView(toQueue, selLp());
        selRemove = selChip(Tr.t("Quitar de la lista"), false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sel.isEmpty() || tab != TAB_LIST) {
                    return;
                }
                for (String u : selUris()) {
                    Playlists.I.remove(listSel, u);
                }
                android.widget.Toast.makeText(MainActivity.this, sel.size() + Tr.t(" quitadas de la lista"),
                        android.widget.Toast.LENGTH_SHORT).show();
                endSelect();
            }
        });
        acts.addView(selRemove, selLp());
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(acts);
        bar.addView(hs);
        return bar;
    }

    private TextView selChip(String label, boolean accent, View.OnClickListener click) {
        TextView t = th.chip(this, label, accent, 16);
        if (click != null) {
            t.setOnClickListener(click);
        }
        return t;
    }

    private LinearLayout.LayoutParams selLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44));
        lp.rightMargin = dp(8);
        return lp;
    }

    private List<String> selUris() {
        List<String> out = new ArrayList<String>();
        for (int i : sel) {
            if (i >= 0 && i < Player.I.tracks.size()) {
                out.add(Player.I.tracks.get(i).uri.toString());
            }
        }
        return out;
    }

    private void startDragSelect(int pos) {
        int idx = shown.get(pos);
        if (!selecting) {
            selecting = true;
            sel.clear();
        }
        dragValue = !sel.contains(idx);
        dragBase = new java.util.HashSet<Integer>(sel);
        dragAnchor = pos;
        dragSel = true;
        list.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        applyRange(pos);
        ui.removeCallbacks(autoScroll);
        ui.post(autoScroll);
    }

    /** Mientras se arrastra, la lista no se desplaza con el dedo: selecciona (y baja sola cerca de los bordes). */
    private boolean dragTouch(MotionEvent e) {
        if (!dragSel) {
            return false;
        }
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_MOVE) {
            dragY = e.getY();
            dragTo(dragY);
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            dragSel = false;
            ui.removeCallbacks(autoScroll);
            if (sel.isEmpty()) {
                endSelect();
            }
            return false; // la lista recibe el soltar (no hace clic: el toque largo ya se usó)
        }
        return false;
    }

    private void dragTo(float y) {
        int pos = list.pointToPosition(dp(40), (int) y);
        if (pos == AdapterView.INVALID_POSITION) {
            pos = y < 0 || y < dp(40) ? list.getFirstVisiblePosition() : list.getLastVisiblePosition();
        }
        if (pos >= 0 && pos < shown.size()) {
            applyRange(pos);
        }
    }

    /** Lo seleccionado antes del arrastre, más (o menos) todo lo que hay entre donde empezó y donde va el dedo. */
    private void applyRange(int pos) {
        sel.clear();
        sel.addAll(dragBase);
        int a = Math.min(dragAnchor, pos);
        int b = Math.max(dragAnchor, pos);
        for (int k = a; k <= b && k < shown.size(); k++) {
            if (dragValue) {
                sel.add(shown.get(k));
            } else {
                sel.remove(shown.get(k));
            }
        }
        updateSel();
    }

    private void toggleSel(int idx) {
        if (!sel.remove(idx)) {
            sel.add(idx);
        }
        if (sel.isEmpty()) {
            endSelect();
        } else {
            updateSel();
        }
    }

    private void endSelect() {
        selecting = false;
        dragSel = false;
        ui.removeCallbacks(autoScroll);
        sel.clear();
        updateSel();
    }

    private void updateSel() {
        selBar.setVisibility(selecting ? View.VISIBLE : View.GONE);
        selCount.setText(sel.size() + (sel.size() == 1 ? Tr.t(" seleccionada") : Tr.t(" seleccionadas")));
        selRemove.setVisibility(tab == TAB_LIST ? View.VISIBLE : View.GONE);
        updateChrome();
        adapter.notifyDataSetChanged();
    }

    /** Biblioteca: 4 bloques grandes que llevan a Listas, Artistas, Canciones y Favoritas. */
    private View buildLibrary() {
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(8), 0, dp(190));
        String[][] blocks = {
            {Tr.t("Listas"), "LISTS", "QUEUE"}, {Tr.t("Artistas"), "ARTISTS", "ARTIST"},
            {Tr.t("Canciones"), "SONGS", "DISC"}, {Tr.t("Favoritas"), "FAVS", "HEART"}};
        libCounts = new TextView[blocks.length];
        LinearLayout row = null;
        for (int i = 0; i < blocks.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(150));
                rl.bottomMargin = dp(10);
                col.addView(row, rl);
            }
            final String what = blocks[i][1];
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setPadding(dp(18), dp(18), dp(18), dp(16));
            b.setBackground(th.card(Lucent.R_CARD));
            DotIconView ic = new DotIconView(this, th);
            ic.set(libIcon(blocks[i][2]), th.accent);
            ic.setClickable(false);
            b.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
            View gap = new View(this);
            b.addView(gap, new LinearLayout.LayoutParams(1, 0, 1f));
            b.addView(text(blocks[i][0], 22, th.ink, th.semi));
            TextView cnt = text("", 13, th.ink2, th.regular);
            cnt.setPadding(0, dp(2), 0, 0);
            b.addView(cnt);
            libCounts[i] = cnt;
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openFromLibrary(what);
                }
            });
            Motion.press(b);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            if (i % 2 == 0) {
                bl.rightMargin = dp(5);
            } else {
                bl.leftMargin = dp(5);
            }
            row.addView(b, bl);
        }
        sv.addView(col);
        return sv;
    }

    private static String[] libIcon(String name) {
        if (name.equals("QUEUE")) {
            return DotIcons.QUEUE;
        } else if (name.equals("ARTIST")) {
            return DotIcons.ARTIST;
        } else if (name.equals("HEART")) {
            return DotIcons.HEART_FILLED;
        }
        return DotIcons.DISC;
    }

    private void openFromLibrary(String what) {
        if (what.equals("LISTS")) {
            startActivity(new Intent(this, ListsActivity.class));
        } else if (what.equals("ARTISTS")) {
            startActivity(new Intent(this, ArtistsActivity.class));
        } else if (what.equals("SONGS")) {
            MusicScreen.openSongs(this, SongsActivity.TAB_ALBUMS, null);
        } else {
            tab = TAB_FAVS;
            refilter();
        }
    }

    /** Números de los bloques de la biblioteca. */
    private void bindLibrary() {
        Player p = Player.I;
        int lists = Playlists.I.names().size() + 1 + SmartLists.COUNT;
        libCounts[0].setText(lists + Tr.t(" listas"));
        libCounts[1].setText(groupsFor(false).size() + Tr.t(" artistas"));
        libCounts[2].setText(p.tracks.size() + Tr.t(" canciones"));
        libCounts[3].setText(p.favCount() + Tr.t(" canciones"));
    }

    // ------------------------------------------------------------------ lista

    private String folderLabel(int idx) {
        return idx < folderOf.length ? folderOf[idx] : "";
    }

    private void playAt(int pos) {
        Player p = Player.I;
        boolean plain = tab == TAB_ALL && search.getText().toString().trim().length() == 0;
        if (plain) {
            p.choose(shown.get(pos));
        } else {
            p.playFrom(new ArrayList<Integer>(shown), pos);
        }
    }

    private void refilter() {
        Player p = Player.I;
        if (folderStamp != p.tracks.size()) {
            folderStamp = p.tracks.size();
            folderOf = new String[folderStamp];
            uriIndex = new java.util.HashMap<String, Integer>();
            for (int i = 0; i < folderStamp; i++) {
                folderOf[i] = p.tracks.get(i).folder();
                uriIndex.put(p.tracks.get(i).uri.toString(), i);
            }
            chipKey = "";
        }
        if (listVersion != Playlists.I.version) {
            listVersion = Playlists.I.version;
            chipKey = "";
            if (tab == TAB_LIST && Playlists.I.find(listSel) == null) {
                tab = TAB_ALL;
            }
        }
        buildChips();
        String raw = search == null ? "" : search.getText().toString();
        sq = SmartSearch.query(raw, Player.searchOpts(this));
        if (scores.length < p.tracks.size()) {
            scores = new int[p.tracks.size() + 64];
        }
        String q = sq == null ? "" : raw;
        shown.clear();
        if (tab == TAB_HOME || tab == TAB_LIB) {
            // el inicio y la biblioteca no usan la lista
        } else if (tab == TAB_LIST) {
            for (String u : Playlists.I.uris(listSel)) {
                Integer i = uriIndex.get(u);
                if (i != null && matches(i, q)) {
                    shown.add(i);
                }
            }
            loadSort();
            if (sortMode != 0) {
                sortShown();
            }
        } else if (tab == TAB_SMART) {
            int n = p.tracks.size();
            long[] mod = new long[n];
            long[] cnt = new long[n];
            long[] last = new long[n];
            boolean[] fav = new boolean[n];
            for (int i = 0; i < n; i++) {
                Player.Track t = p.tracks.get(i);
                String u = t.uri.toString();
                mod[i] = t.modMs;
                cnt[i] = Meta.count(u);
                last[i] = Meta.last(u);
                fav[i] = p.isFav(t.uri);
            }
            for (int i : SmartLists.build(smartSel, mod, cnt, last, fav, System.currentTimeMillis())) {
                if (matches(i, q)) {
                    shown.add(i);
                }
            }
        } else if (tab == TAB_ARTIST || tab == TAB_ALBUM) {
            groups.clear();
            List<Groups.Group> all = groupsFor(tab == TAB_ALBUM);
            Groups.Group open = null;
            if (groupSel != null) {
                for (Groups.Group g : all) {
                    if (g.key.equals(groupSel)) {
                        open = g;
                        break;
                    }
                }
                if (open == null) {
                    groupSel = null;
                }
            }
            if (open == null) {
                for (Groups.Group g : all) {
                    if (sq == null || SmartSearch.score(new SmartSearch.Entry(g.name, g.name, "", "", ""), sq) > 0) {
                        groups.add(g);
                        shown.add(g.tracks.get(0));
                    }
                }
            } else {
                List<Integer> order = open.tracks;
                artistInfo = null;
                if (tab == TAB_ARTIST && open.key.length() > 0) {
                    // página del artista: sus álbumes y después sus singles, con un resumen en la barra de estado
                    ArrayList<String> al = new ArrayList<String>(p.tracks.size());
                    ArrayList<String> ti = new ArrayList<String>(p.tracks.size());
                    for (Player.Track t : p.tracks) {
                        al.add(t.album);
                        ti.add(t.display());
                    }
                    int[] cn = new int[2];
                    order = Groups.artistPage(open.tracks, al, ti, cn);
                    artistInfo = artistSummary(open.tracks, cn);
                }
                for (int i : order) {
                    if (matches(i, q)) {
                        shown.add(i);
                    }
                }
            }
        } else if (tab == TAB_RECENT || tab == TAB_TOP) {
            final boolean top = tab == TAB_TOP;
            ArrayList<Integer> all = new ArrayList<Integer>();
            for (int i = 0; i < p.tracks.size(); i++) {
                if (Meta.count(p.tracks.get(i).uri.toString()) > 0 && matches(i, q)) {
                    all.add(i);
                }
            }
            final Player pp = p;
            java.util.Collections.sort(all, new java.util.Comparator<Integer>() {
                @Override
                public int compare(Integer a, Integer b) {
                    String ua = pp.tracks.get(a).uri.toString();
                    String ub = pp.tracks.get(b).uri.toString();
                    long x = top ? Meta.count(ua) : Meta.last(ua);
                    long y = top ? Meta.count(ub) : Meta.last(ub);
                    return x == y ? 0 : (x < y ? 1 : -1);
                }
            });
            shown.addAll(all);
        } else {
            for (int i = 0; i < p.tracks.size(); i++) {
                if (tab == TAB_FAVS && !p.isFav(p.tracks.get(i).uri)) {
                    continue;
                }
                if (tab == TAB_FOLDER && !folderOf[i].equals(folderSel)) {
                    continue;
                }
                if (matches(i, q)) {
                    shown.add(i);
                }
            }
        }
        if (sq != null && sq.o.relevance && shown.size() > 1 && !groupList()) {
            sortByScore();
        }
        boolean none = p.count() == 0 && !p.isScanning();
        boolean isHome = tab == TAB_HOME;
        boolean isLib = tab == TAB_LIB;
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        list.setVisibility(none || isHome || isLib ? View.GONE : View.VISIBLE);
        home.setVisibility(none || !isHome ? View.GONE : View.VISIBLE);
        lib.setVisibility(none || !isLib ? View.GONE : View.VISIBLE);
        if (isLib && !none) {
            bindLibrary();
        }
        if (tab != shownTab && selecting) {
            selecting = false;
            sel.clear();
            selBar.setVisibility(View.GONE);
        }
        if (tab != shownTab) {
            // al cambiar de sección, lo nuevo entra con un fundido corto
            shownTab = tab;
            if (isLib) {
                Motion.stagger((android.view.ViewGroup) ((android.view.ViewGroup) lib).getChildAt(0), 4);
            } else if (!isHome) {
                Motion.enter(list);
            }
        }
        boolean showHeader = tab == TAB_LIST && !none;
        listHeader.setVisibility(showHeader ? View.VISIBLE : View.GONE);
        if (showHeader) {
            bindListHeader();
        }
        if (isHome && !none) {
            home.refresh();
        }
        if (none) {
            searchBox.setVisibility(View.GONE);
        }
        if (p.isScanning()) {
            status.setText(Tr.t("ESCANEANDO… ") + p.scanCount());
        } else if (p.count() == 0 || isHome || isLib) {
            status.setText("");
        } else if (groupList()) {
            status.setText(groups.size() + (tab == TAB_ALBUM ? Tr.t(" ÁLBUMES") : Tr.t(" ARTISTAS")));
        } else if (tab == TAB_ARTIST && artistInfo != null && sq == null) {
            status.setText(artistInfo);
        } else {
            status.setText(shown.size() + Tr.t(" canciones")
                    + ((tab == TAB_RECENT || tab == TAB_TOP) && shown.isEmpty() ? Tr.t(" · REPRODUCE ALGO") : "")
                    + (tab == TAB_SMART ? " · " + Tr.t(SmartLists.help(smartSel)) : ""));
        }
        adapter.notifyDataSetChanged();
        updateChrome();
    }

    /** Resumen de la página del artista abierta (null si no hay ninguna). */
    private String artistInfo;

    /** «12 CANCIONES · 2 ÁLBUMES · 3 SINGLES · 47 MIN · MÁS ESCUCHADA: …» con lo que haya. */
    private String artistSummary(List<Integer> tracks, int[] cn) {
        Player p = Player.I;
        long ms = 0;
        long best = 0;
        String top = null;
        for (int i : tracks) {
            Player.Track t = p.tracks.get(i);
            ms += t.durMs;
            long c = Meta.count(t.uri.toString());
            if (c > best) {
                best = c;
                top = t.display();
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(tracks.size()).append(tracks.size() == 1 ? Tr.t(" CANCIÓN") : Tr.t(" CANCIONES"));
        if (cn[0] > 0) {
            sb.append(" · ").append(cn[0]).append(cn[0] == 1 ? Tr.t(" ÁLBUM") : Tr.t(" ÁLBUMES"));
        }
        if (cn[1] > 0) {
            sb.append(" · ").append(cn[1]).append(cn[1] == 1 ? Tr.t(" SINGLE") : Tr.t(" SINGLES"));
        }
        long min = Math.round(ms / 60000.0);
        if (min > 0) {
            sb.append(" · ").append(min >= 60 ? (min / 60) + " H " + (min % 60) + " MIN" : min + " MIN");
        }
        if (top != null) {
            sb.append(Tr.t(" · MÁS ESCUCHADA: ")).append(top.toUpperCase(Locale.ROOT));
        }
        return sb.toString();
    }

    /**
     * Abre la página del álbum o del artista que piden la pantalla del scratch o Big Picture (GoTo) y deja a la
     * vista la canción que sonaba.
     */
    private void handleGoto(Intent in) {
        if (in == null || !in.hasExtra(GoTo.EXTRA_KEY)) {
            return;
        }
        String key = in.getStringExtra(GoTo.EXTRA_KEY);
        boolean album = in.getBooleanExtra(GoTo.EXTRA_ALBUM, false);
        final String uri = in.getStringExtra(GoTo.EXTRA_URI);
        in.removeExtra(GoTo.EXTRA_KEY);
        if (searchOpen) {
            toggleSearch();
        }
        tab = album ? TAB_ALBUM : TAB_ARTIST;
        groupSel = key;
        refilter();
        if (uri == null) {
            return;
        }
        for (int pos = 0; pos < shown.size(); pos++) {
            if (Player.I.tracks.get(shown.get(pos)).uri.toString().equals(uri)) {
                final int fp = pos;
                list.post(new Runnable() {
                    @Override
                    public void run() {
                        list.setSelectionFromTop(fp, dp(80));
                    }
                });
                break;
            }
        }
    }

    /** Una lista que piden abrir (Listas de Claude) o listas que llegan compartidas desde la app de Claude. */
    private void handleIncoming(Intent in) {
        if (in == null) {
            return;
        }
        String o = in.getStringExtra(EXTRA_OPEN);
        if (o != null) {
            in.removeExtra(EXTRA_OPEN);
            if (searchOpen) {
                toggleSearch();
            }
            openFromHome(o);
            refilter();
            return;
        }
        String l = in.getStringExtra(EXTRA_LIST);
        if (l != null) {
            in.removeExtra(EXTRA_LIST);
            if (searchOpen) {
                toggleSearch();
            }
            tab = TAB_LIST;
            listSel = l;
            refilter();
            return;
        }
        ClaudeLists.fromShare(this, th, in);
    }

    /** Lista de artistas o de álbumes (sin ninguno abierto): cada fila es un grupo, no una canción. */
    private boolean groupList() {
        return (tab == TAB_ARTIST || tab == TAB_ALBUM) && groupSel == null;
    }

    private List<Groups.Group> groupCache;
    private long groupSig = -1;
    private boolean groupCacheAlbum;

    /** Artistas o álbumes de la biblioteca; se rehacen solo si cambian las canciones o sus etiquetas. */
    private List<Groups.Group> groupsFor(boolean byAlbum) {
        Player p = Player.I;
        long sig = p.tracks.size();
        for (Player.Track t : p.tracks) {
            sig = sig * 31 + t.artist.hashCode() * 7 + t.album.hashCode();
        }
        if (groupCache != null && sig == groupSig && byAlbum == groupCacheAlbum) {
            return groupCache;
        }
        ArrayList<String> ar = new ArrayList<String>(p.tracks.size());
        ArrayList<String> al = new ArrayList<String>(p.tracks.size());
        ArrayList<String> fi = new ArrayList<String>(p.tracks.size());
        for (Player.Track t : p.tracks) {
            ar.add(t.artist);
            al.add(t.album);
            fi.add(t.name);
        }
        groupCache = Groups.build(ar, al, fi, byAlbum);
        groupSig = sig;
        groupCacheAlbum = byAlbum;
        return groupCache;
    }

    private String groupName(Groups.Group g) {
        if (g.name.length() == 0) {
            return tab == TAB_ALBUM ? Tr.t("SIN ÁLBUM") : Tr.t("ARTISTA DESCONOCIDO");
        }
        return g.name;
    }

    /** Búsqueda inteligente de esta pasada de refilter (null si no se busca nada) y puntos de cada canción. */
    private SmartSearch.Query sq;
    private int[] scores = new int[0];

    private boolean matches(int i, String q) {
        if (sq == null) {
            return true;
        }
        int s = SmartSearch.score(Player.I.tracks.get(i).searchEntry(), sq);
        scores[i] = s;
        return s > 0;
    }

    /** Al buscar: lo que más se parece arriba; en los empates se queda el orden de la lista. */
    private void sortByScore() {
        final int[] sc = scores;
        final java.util.HashMap<Integer, Integer> pos = new java.util.HashMap<Integer, Integer>();
        for (int k = 0; k < shown.size(); k++) {
            pos.put(shown.get(k), k);
        }
        java.util.Collections.sort(shown, new java.util.Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                if (sc[a] != sc[b]) {
                    return sc[a] > sc[b] ? -1 : 1;
                }
                return pos.get(a) - pos.get(b);
            }
        });
    }

    /** Pestañas: CANCIONES, FAVORITAS y una por carpeta. Solo se reconstruyen si cambia algo. */
    private void buildChips() {
        String key = folderStamp + "|" + metaStamp + "|" + tab + "|" + folderSel + "|" + listSel + "|" + Playlists.I.version
                + "|" + groupSel + "|" + smartSel;
        if (key.equals(chipKey)) {
            return;
        }
        chipKey = key;
        chips.removeAllViews();
        // Lab: INICIO está en la barra de abajo
        if (false) addChip(Tr.t("INICIO"), tab == TAB_HOME, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tab = TAB_HOME;
                refilter();
            }
        });
        addChip(Tr.t("Canciones"), tab == TAB_ALL, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tab = TAB_ALL;
                refilter();
            }
        });
        addChip(Tr.t("Favoritas"), tab == TAB_FAVS, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tab = TAB_FAVS;
                refilter();
            }
        });
        addChip(Tr.t("Recientes"), tab == TAB_RECENT, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tab = TAB_RECENT;
                refilter();
            }
        });
        addChip(Tr.t("Top"), tab == TAB_TOP, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tab = TAB_TOP;
                refilter();
            }
        });
        String artLabel = Tr.t("ARTISTAS");
        String albLabel = Tr.t("ÁLBUMES");
        if (groupSel != null && (tab == TAB_ARTIST || tab == TAB_ALBUM)) {
            String sel = "‹ " + (groupSel.length() == 0 ? (tab == TAB_ALBUM ? Tr.t("SIN ÁLBUM")
                    : Tr.t("ARTISTA DESCONOCIDO")) : groupDisplay(groupSel));
            if (tab == TAB_ARTIST) {
                artLabel = sel.toUpperCase(Locale.ROOT);
            } else {
                albLabel = sel.toUpperCase(Locale.ROOT);
            }
        }
        // ARTISTAS, ÁLBUMES y las listas ✦ ya no van en la barra (están en el inicio); solo sale el chip de lo abierto
        if (tab == TAB_ARTIST) addChip(artLabel, tab == TAB_ARTIST, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tab = TAB_ARTIST;
                groupSel = null;
                refilter();
            }
        });
        if (tab == TAB_ALBUM) addChip(albLabel, tab == TAB_ALBUM, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                tab = TAB_ALBUM;
                groupSel = null;
                refilter();
            }
        });
        for (int k = 0; k < SmartLists.COUNT; k++) {
            if (tab != TAB_SMART || smartSel != k) {
                continue;
            }
            final int kind = k;
            TextView sc = addChip("✦ " + Tr.t(SmartLists.name(k)), tab == TAB_SMART && smartSel == k,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            tab = TAB_SMART;
                            smartSel = kind;
                            refilter();
                        }
                    });
            sc.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    Toast.makeText(MainActivity.this, Tr.t(SmartLists.help(kind)), Toast.LENGTH_LONG).show();
                    return true;
                }
            });
        }
        for (final String name : Playlists.I.names()) {
            final String label = name;
            TextView chip = addChip(label, tab == TAB_LIST && name.equals(listSel), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    tab = TAB_LIST;
                    listSel = name;
                    refilter();
                }
            });
            chip.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showListMenu(v, name);
                    return true;
                }
            });
        }
        addChip(Tr.t("+ Nueva lista"), false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PlaylistUi.promptName(MainActivity.this, new PlaylistUi.Name() {
                    @Override
                    public void onName(String name) {
                        if (Playlists.I.create(name)) {
                            tab = TAB_LIST;
                            listSel = name;
                            refilter();
                            askListFolder(name);
                        }
                    }
                });
            }
        });
        TreeMap<String, Integer> folders = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
        for (String f : folderOf) {
            Integer n = folders.get(f);
            folders.put(f, n == null ? 1 : n + 1);
        }
        for (final java.util.Map.Entry<String, Integer> en : folders.entrySet()) {
            final String f = en.getKey();
            String label = f.length() == 0 ? Tr.t("Raíz") : f;
            addChip(label, tab == TAB_FOLDER && f.equals(folderSel), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    tab = TAB_FOLDER;
                    folderSel = f;
                    refilter();
                }
            });
        }
    }

    private String groupDisplay(String key) {
        if (groupCache != null) {
            for (Groups.Group g : groupCache) {
                if (g.key.equals(key)) {
                    return g.name;
                }
            }
        }
        return key;
    }

    private TextView addChip(String label, boolean selected, View.OnClickListener click) {
        TextView t = th.chip(this, label, selected, 16);
        t.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(44));
        lp.rightMargin = dp(8);
        chips.addView(t, lp);
        return t;
    }

    // ------------------------------------------------------------------ menús

    private void showMainMenu(View anchor) {
        DotMenu.show(this, th, anchor,
                // En la versión de Google Play no hay nada de Spotify: solo importar listas desde archivo (CSV o M3U)
                new String[] {Tr.t("ELEGIR CARPETA"), Tr.t("RESCANEAR"), Tr.t("ABRIR ARCHIVO"),
                        Flavor.PERSONAL ? Tr.t("IMPORTAR DE SPOTIFY") : Tr.t("IMPORTAR LISTA"),
                        Tr.t("FALTANTES"), Tr.t("DIAGNÓSTICO"), Tr.t("ESTADÍSTICAS"), Tr.t("AJUSTES")},
                new DotMenu.Picked() {
                    @Override
                    public void onPick(int id) {
                        if (id == 0) {
                            pickFolder();
                        } else if (id == 1) {
                            if (Player.I.hasLibraryFolder() && !Player.I.isScanning()) {
                                Player.I.rescan();
                            }
                        } else if (id == 2) {
                            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType("audio/*");
                            startActivityForResult(i, REQ_OPEN);
                        } else if (id == 3) {
                            if (Flavor.PERSONAL) {
                                chooseImportMethod();
                            } else {
                                pickListFiles();
                            }
                        } else if (id == 4) {
                            showMissing(Imports.missing(MainActivity.this, Player.I.tracks));
                        } else if (id == 5) {
                            String head = Tr.t("Canciones en la biblioteca: ") + Player.I.tracks.size()
                                    + (Player.I.isScanning() ? Tr.t("\nEscaneando… ") + Player.I.scanCount() : "")
                                    + Tr.t("\nCarpeta guardada: ") + (Player.I.hasLibraryFolder() ? Tr.t("sí") : "no") + "\n\n";
                            new DotDialog(MainActivity.this, th).title(Tr.t("DIAGNÓSTICO"))
                                    .message(head + Library.report)
                                    .button(Tr.t("CERRAR"), Lucent.GLASS, null).show();
                        } else if (id == 6) {
                            startActivity(new Intent(MainActivity.this, StatsActivity.class));
                        } else {
                            startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                        }
                    }
                });
    }

    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        // también escritura: la necesita el editor de etiquetas para guardar en los archivos
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_TREE);
    }

    private void showSongStats(Player.Track t) {
        final Map<String, String[]> tags = new HashMap<String, String[]>();
        for (Player.Track x : Player.I.tracks) {
            tags.put(x.uri.toString(), new String[] {x.display(), x.artist, x.album});
        }
        Stats st = new Stats(PlayLog.all(), new Stats.Info() {
            @Override
            public String[] tags(String uri) {
                return tags.get(uri);
            }
        }, java.util.TimeZone.getDefault());
        String u = t.uri.toString();
        Stats.Row r = st.track(u);
        java.text.DateFormat df = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM);
        long first = st.firstListen(u);
        long last = Meta.last(u);
        String msg;
        if (r == null || (r.plays == 0 && r.secs == 0)) {
            msg = Tr.t("Aún sin escuchas registradas.");
        } else {
            int rank = st.rankOf(u);
            msg = Tr.t("Reproducciones: ") + r.plays + Tr.t("\nTiempo: ") + Stats.duration(r.secs)
                    + (rank > 0 ? Tr.t("\nPuesto en tu top: ") + rank : "")
                    + (first > 0 ? Tr.t("\nPrimera vez: ") + df.format(new java.util.Date(first)) : "")
                    + (last > 0 ? Tr.t("\nÚltima vez: ") + df.format(new java.util.Date(last)) : "");
        }
        new DotDialog(this, th).title(Tr.t("ESTADISTICAS")).message(t.display() + "\n\n" + msg)
                .button(Tr.t("CERRAR"), Lucent.GLASS, null).show();
    }

    private static final int A_NEXT = 0;
    private static final int A_QUEUE = 1;
    private static final int A_ADD = 2;
    private static final int A_REMOVE = 3;
    private static final int A_UP = 4;
    private static final int A_DOWN = 5;
    private static final int A_MOVE = 6;
    private static final int A_FAV = 7;
    private static final int A_EDIT = 8;
    private static final int A_STATS = 9;

    private void showTrackMenu(View anchor, final int idx) {
        final Player p = Player.I;
        final Player.Track t = p.tracks.get(idx);
        final boolean inList = tab == TAB_LIST;
        // Mover solo tiene sentido con la lista completa a la vista (sin filtrar con la búsqueda).
        final boolean canMove = inList && sortMode == 0 && search.getText().toString().trim().length() == 0;
        final ArrayList<Integer> acts = new ArrayList<Integer>();
        final ArrayList<String> labs = new ArrayList<String>();
        acts.add(A_NEXT);
        labs.add(Tr.t("REPRODUCIR A CONTINUACIÓN"));
        acts.add(A_QUEUE);
        labs.add(Tr.t("AÑADIR A TU COLA"));
        acts.add(A_ADD);
        labs.add(Tr.t("AÑADIR A LISTA…"));
        if (inList) {
            acts.add(A_REMOVE);
            labs.add(Tr.t("QUITAR DE ESTA LISTA"));
        }
        if (canMove) {
            acts.add(A_UP);
            labs.add(Tr.t("SUBIR UN PUESTO"));
            acts.add(A_DOWN);
            labs.add(Tr.t("BAJAR UN PUESTO"));
            acts.add(A_MOVE);
            labs.add(Tr.t("MOVER A LA POSICIÓN…"));
        }
        acts.add(A_FAV);
        labs.add(p.isFav(t.uri) ? Tr.t("QUITAR DE FAVORITAS") : Tr.t("AÑADIR A FAVORITAS"));
        acts.add(A_EDIT);
        labs.add(Tr.t("EDITAR NOMBRE…"));
        acts.add(A_STATS);
        labs.add(Tr.t("ESTADÍSTICAS"));
        final View a = anchor;
        DotMenu.show(this, th, anchor, labs.toArray(new String[0]), new DotMenu.Picked() {
            @Override
            public void onPick(int id) {
                final String uri = t.uri.toString();
                switch (acts.get(id)) {
                    case A_NEXT:
                        p.addToQueue(idx, true);
                        break;
                    case A_QUEUE:
                        p.addToQueue(idx, false);
                        break;
                    case A_ADD:
                        final List<String> one = new ArrayList<String>();
                        one.add(uri);
                        a.post(new Runnable() {
                            @Override
                            public void run() {
                                PlaylistUi.pick(MainActivity.this, th, a, one, null);
                            }
                        });
                        break;
                    case A_REMOVE:
                        Playlists.I.remove(listSel, uri);
                        break;
                    case A_UP:
                        Playlists.I.move(listSel, uri, Playlists.I.indexOf(listSel, uri) - 1);
                        refilter();
                        break;
                    case A_DOWN:
                        Playlists.I.move(listSel, uri, Playlists.I.indexOf(listSel, uri) + 1);
                        refilter();
                        break;
                    case A_MOVE:
                        PlaylistUi.promptPosition(MainActivity.this, Playlists.I.indexOf(listSel, uri) + 1,
                                Playlists.I.size(listSel), new PlaylistUi.IntCb() {
                                    @Override
                                    public void on(int pos) {
                                        Playlists.I.move(listSel, uri, pos - 1);
                                        refilter();
                                    }
                                });
                        break;
                    case A_FAV:
                        p.toggleFav(t.uri);
                        break;
                    case A_EDIT:
                        PlaylistUi.editTrack(MainActivity.this, t, new Runnable() {
                            @Override
                            public void run() {
                                refilter();
                                mini.refresh();
                            }
                        });
                        break;
                    default:
                        showSongStats(t);
                        break;
                }
            }
        });
    }

    /** Cabecera de la lista abierta: su portada (mosaico o propia), el nombre y cuántas canciones tiene. */
    /** Reproduce la lista que se ve: de la primera a la última, o desde una al azar y el resto mezclado si el aleatorio está activo. */
    private void playWholeList() {
        if (shown.isEmpty()) {
            return;
        }
        Player p = Player.I;
        int start = p.isShuffle() ? new java.util.Random().nextInt(shown.size()) : 0;
        p.playFrom(new ArrayList<Integer>(shown), start);
    }

    private void bindListHeader() {
        listShuffle.set(DotIcons.SHUFFLE, Player.I.isShuffle() ? th.accent : th.ink);
        String k = listSel + "|" + Playlists.I.version + "|" + Tr.lang;
        if (k.equals(headerKey)) {
            return;
        }
        headerKey = k;
        listName.setText(listSel);
        listCount.setText(Playlists.I.size(listSel) + Tr.t(" CANCIONES"));
        CoverCache.intoPlaylist(this, listCover, listSel);
    }

    private void loadSort() {
        if (listSel == null || listSel.equals(sortFor)) {
            return;
        }
        sortFor = listSel;
        android.content.SharedPreferences sp = Lucent.prefs(this);
        sortMode = sp.getInt("sortm_" + listSel, 0);
        sortDesc = sp.getBoolean("sortd_" + listSel, false);
    }

    private void saveSort() {
        if (listSel != null) {
            Lucent.prefs(this).edit().putInt("sortm_" + listSel, sortMode)
                    .putBoolean("sortd_" + listSel, sortDesc).apply();
        }
    }

    private static int cmpText(String a, String b) {
        boolean ea = a.length() == 0;
        boolean eb = b.length() == 0;
        if (ea || eb) {
            return ea == eb ? 0 : (ea ? 1 : -1);
        }
        return a.compareToIgnoreCase(b);
    }

    /** Ordena la lista que se ve según el modo elegido (los vacíos siempre al final). */
    private void sortShown() {
        final Player p = Player.I;
        final int mode = sortMode;
        final boolean desc = sortDesc;
        java.util.Collections.sort(shown, new java.util.Comparator<Integer>() {
            @Override
            public int compare(Integer x, Integer y) {
                Player.Track a = p.tracks.get(x);
                Player.Track b = p.tracks.get(y);
                int c;
                if (mode == 1) {
                    c = cmpText(a.display(), b.display());
                } else if (mode == 2) {
                    c = cmpText(a.artist, b.artist);
                } else if (mode == 3) {
                    c = cmpText(a.album, b.album);
                } else {
                    boolean za = a.durMs <= 0;
                    boolean zb = b.durMs <= 0;
                    if (za || zb) {
                        c = za == zb ? 0 : (za ? 1 : -1);
                        return c != 0 ? c : cmpText(a.display(), b.display());
                    }
                    c = a.durMs < b.durMs ? -1 : (a.durMs > b.durMs ? 1 : 0);
                }
                if (c != 0 && desc) {
                    boolean ea = (mode == 2 ? a.artist : (mode == 3 ? a.album : a.display())).length() == 0;
                    boolean eb = (mode == 2 ? b.artist : (mode == 3 ? b.album : b.display())).length() == 0;
                    if (!(mode >= 2 && mode <= 3 && (ea || eb))) {
                        c = -c;
                    }
                }
                return c != 0 ? c : cmpText(a.display(), b.display());
            }
        });
    }

    private void showSortMenu(View anchor) {
        if (Playlists.I.find(listSel) == null) {
            return;
        }
        loadSort();
        final String[] names = {Tr.t("ORDEN DE LA LISTA"), Tr.t("TÍTULO A–Z"), Tr.t("ARTISTA"), Tr.t("ÁLBUM"),
                Tr.t("DURACIÓN")};
        final ArrayList<String> labels = new ArrayList<String>();
        for (int i = 0; i < names.length; i++) {
            labels.add((i == sortMode ? "● " : "") + names[i]);
        }
        if (sortMode != 0) {
            labels.add(sortDesc ? Tr.t("ORDEN ASCENDENTE") : Tr.t("ORDEN DESCENDENTE"));
            labels.add(Tr.t("GUARDAR ESTE ORDEN EN LA LISTA"));
        }
        DotMenu.show(this, th, anchor, labels.toArray(new String[0]), new DotMenu.Picked() {
            @Override
            public void onPick(int id) {
                if (id < names.length) {
                    sortMode = id;
                    sortDesc = false;
                    saveSort();
                    refilter();
                } else if (id == names.length) {
                    sortDesc = !sortDesc;
                    saveSort();
                    refilter();
                } else {
                    if (search.getText().toString().trim().length() > 0) {
                        Toast.makeText(MainActivity.this, Tr.t("Borra la búsqueda para guardar el orden"),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ArrayList<String> uris = new ArrayList<String>();
                    for (int i : shown) {
                        uris.add(Player.I.tracks.get(i).uri.toString());
                    }
                    Playlists.I.setOrder(listSel, uris);
                    sortMode = 0;
                    sortDesc = false;
                    saveSort();
                    Toast.makeText(MainActivity.this, Tr.t("Orden guardado en la lista"),
                            Toast.LENGTH_SHORT).show();
                    refilter();
                }
            }
        });
    }

    /** Opciones de una lista: renombrar, cambiar o quitar la portada, carpeta, borrar. */
    private static final int L_RENAME = 0;
    private static final int L_COVER = 1;
    private static final int L_NOCOVER = 2;
    private static final int L_FOLDER = 3;
    private static final int L_REFRESH = 4;
    private static final int L_UNLINK = 5;
    private static final int L_DELETE = 6;
    private static final int L_EXPORT = 7;
    private static final int L_AUTOMIX = 9;
    private static final int REQ_EXPORT = 8;
    private String exportTarget = "";

    /** Pregunta si la lista nueva debe enlazarse a su propia carpeta de canciones. */
    private void askListFolder(final String name) {
        new DotDialog(this, th).title(Tr.t("CARPETA DE LA LISTA"))
                .message(Tr.t("¿Quieres que esta lista use su propia carpeta? Sus canciones se añadirán solas."))
                .button(Tr.t("SIN CARPETA"), Lucent.GLASS, null)
                .button(Tr.t("ELEGIR CARPETA"), Lucent.ACCENT, new Runnable() {
                    @Override
                    public void run() {
                        pickListFolder(name);
                    }
                }).show();
    }

    private void pickListFolder(String name) {
        folderTarget = name;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_LISTFOLDER);
    }

    private void writeM3u(String list, Uri dest) {
        ArrayList<M3u.Entry> es = new ArrayList<M3u.Entry>();
        for (String u : Playlists.I.uris(list)) {
            Player.Track found = null;
            for (Player.Track t : Player.I.tracks) {
                if (t.uri.toString().equals(u)) {
                    found = t;
                    break;
                }
            }
            if (found != null) {
                es.add(new M3u.Entry(found.name, found.artist, found.display(), (int) (found.durMs / 1000)));
            }
        }
        try {
            java.io.OutputStream o = getContentResolver().openOutputStream(dest, "wt");
            o.write(M3u.write(list, es).getBytes("UTF-8"));
            o.close();
            Toast.makeText(this, Tr.t("Lista exportada: ") + es.size(), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, Tr.t("No se pudo exportar la lista"), Toast.LENGTH_SHORT).show();
        }
    }

    private void showListMenu(View anchor, final String name) {
        final boolean hasCover = Playlists.I.cover(name) != null;
        final boolean linked = Playlists.I.folder(name) != null;
        final ArrayList<Integer> codes = new ArrayList<Integer>();
        final ArrayList<String> labels = new ArrayList<String>();
        codes.add(L_RENAME);
        labels.add(Tr.t("RENOMBRAR LISTA"));
        codes.add(L_COVER);
        labels.add(hasCover ? Tr.t("CAMBIAR PORTADA…") : Tr.t("ELEGIR PORTADA…"));
        if (hasCover) {
            codes.add(L_NOCOVER);
            labels.add(Tr.t("QUITAR PORTADA PROPIA"));
        }
        codes.add(L_FOLDER);
        labels.add(linked ? Tr.t("CAMBIAR CARPETA…") : Tr.t("ENLAZAR CARPETA…"));
        if (linked) {
            codes.add(L_REFRESH);
            labels.add(Tr.t("ACTUALIZAR DESDE LA CARPETA"));
            codes.add(L_UNLINK);
            labels.add(Tr.t("DESENLAZAR CARPETA"));
        }
        codes.add(L_EXPORT);
        labels.add(Tr.t("EXPORTAR COMO M3U…"));
        if (Flavor.PERSONAL) {
            codes.add(L_AUTOMIX);
            labels.add(Tr.t("AUTOMIX (EXPERIMENTAL)"));
        }
        codes.add(L_DELETE);
        labels.add(Tr.t("BORRAR LISTA"));
        DotMenu.show(this, th, anchor, labels.toArray(new String[0]), new DotMenu.Picked() {
            @Override
            public void onPick(int id) {
                int code = codes.get(id);
                if (code == L_RENAME) {
                    PlaylistUi.promptRename(MainActivity.this, name, new PlaylistUi.Name() {
                        @Override
                        public void onName(String n) {
                            if (Playlists.I.rename(name, n)) {
                                if (name.equals(listSel)) {
                                    listSel = Playlists.I.find(n);
                                }
                                refilter();
                            }
                        }
                    });
                } else if (code == L_COVER) {
                    coverTarget = name;
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("image/*");
                    startActivityForResult(i, REQ_COVER);
                } else if (code == L_NOCOVER) {
                    Playlists.I.setCover(name, null);
                    refilter();
                } else if (code == L_FOLDER) {
                    pickListFolder(name);
                } else if (code == L_REFRESH) {
                    Player.I.refreshListFolder(name);
                } else if (code == L_UNLINK) {
                    Playlists.I.setFolder(name, null);
                    refilter();
                } else if (code == L_AUTOMIX) {
                    automix(name);
                } else if (code == L_EXPORT) {
                    exportTarget = name;
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("audio/x-mpegurl");
                    i.putExtra(Intent.EXTRA_TITLE, name + ".m3u8");
                    startActivityForResult(i, REQ_EXPORT);
                } else {
                    Playlists.I.delete(name);
                }
            }
        });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_LISTFOLDER) {
            if (res == RESULT_OK && data != null && data.getData() != null && folderTarget.length() > 0) {
                Uri tree = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(tree,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (RuntimeException ignored) {
                }
                Player.I.addFolder(tree, folderTarget);
            }
            folderTarget = "";
            return;
        }
        if (req == REQ_COVER) {
            if (res == RESULT_OK && data != null && data.getData() != null && coverTarget.length() > 0) {
                final Uri src = data.getData();
                final String target = coverTarget;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final java.io.File f = CoverCache.importImage(MainActivity.this, src);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (f == null) {
                                    Toast.makeText(MainActivity.this, Tr.t("No se pudo usar esa imagen"),
                                            Toast.LENGTH_SHORT).show();
                                } else {
                                    Playlists.I.setCover(target, f.getPath());
                                    refilter();
                                }
                            }
                        });
                    }
                }).start();
            }
            return;
        }
        if (req == REQ_EXPORT) {
            if (res == RESULT_OK && data != null && data.getData() != null && exportTarget.length() > 0) {
                writeM3u(exportTarget, data.getData());
            }
            exportTarget = "";
            return;
        }
        if (req == REQ_WEB) {
            if (res == RESULT_OK) {
                fetchPlaylistsDialog();
            }
            return;
        }
        if (res == RESULT_OK && data != null && req == REQ_CSV) {
            ArrayList<Uri> us = new ArrayList<Uri>();
            if (data.getClipData() != null) {
                for (int k = 0; k < data.getClipData().getItemCount(); k++) {
                    us.add(data.getClipData().getItemAt(k).getUri());
                }
            } else if (data.getData() != null) {
                us.add(data.getData());
            }
            importCsvs(us);
            return;
        }
        if (res != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (req == REQ_TREE) {
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (RuntimeException e) {
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (RuntimeException ignored) {
                }
            }
            Player.I.scan(uri);
        } else if (req == REQ_OPEN) {
            Player.I.openSingle(uri, displayName(uri).toUpperCase(Locale.ROOT));
        }
    }

    /** Importa listas de Spotify (CSV de Exportify): empareja con tus archivos y crea una lista por CSV. */
    private void importCsvs(final ArrayList<Uri> uris) {
        Toast.makeText(this, Tr.t("Importando…"), Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder report = new StringBuilder();
                final StringBuilder missingAll = new StringBuilder();
                final ArrayList<SpotifyImport.Row> missingRows = new ArrayList<SpotifyImport.Row>();
                ArrayList<SpotifyImport.Cand> local = new ArrayList<SpotifyImport.Cand>();
                for (Player.Track t : Player.I.tracks) {
                    local.add(new SpotifyImport.Cand(t.title, t.artist, t.name));
                }
                for (Uri u : uris) {
                    String name = displayName(u);
                    String listName = name.replaceAll("(?i)\\.csv$", "").replace('_', ' ').trim();
                    if (listName.length() == 0) {
                        listName = Flavor.PERSONAL ? "SPOTIFY" : Tr.t("LISTA IMPORTADA");
                    }
                    try {
                        java.io.InputStream in = getContentResolver().openInputStream(u);
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while (in != null && (n = in.read(buf)) > 0) {
                            bo.write(buf, 0, n);
                        }
                        if (in != null) {
                            in.close();
                        }
                        java.util.List<SpotifyImport.Row> rows =
                                SpotifyImport.parseTracks(new String(bo.toByteArray(), "UTF-8"));
                        if (rows.isEmpty()) {
                            report.append(listName).append((Flavor.PERSONAL ? Tr.t(": no parece un CSV de Exportify\n") : Tr.t(": no parece una lista CSV o M3U\n")));
                            continue;
                        }
                        Imports.save(MainActivity.this, listName, rows);
                        SpotifyImport.Result r = SpotifyImport.match(rows, local);
                        missingRows.addAll(r.missing);
                        ArrayList<String> uu = new ArrayList<String>();
                        for (int i : r.matched) {
                            uu.add(Player.I.tracks.get(i).uri.toString());
                        }
                        if (!uu.isEmpty()) {
                            Playlists.I.create(listName);
                            Playlists.I.add(Playlists.I.find(listName) == null ? listName
                                    : Playlists.I.find(listName), uu);
                        }
                        report.append(listName).append(": ").append(r.matched.size()).append(Tr.t(" de "))
                                .append(r.total).append("\n");
                        for (SpotifyImport.Row m : r.missing) {
                            missingAll.append(m).append('\n');
                        }
                    } catch (Exception e) {
                        report.append(listName).append(Tr.t(": error al leer\n"));
                    }
                }
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        showImportResult(report.toString(), missingAll.toString(), missingRows);
                    }
                });
            }
        }, "csv").start();
    }

    private void showImportResult(String report, final String missing,
                                  final java.util.List<SpotifyImport.Row> rows) {
        String warn = Player.I.count() == 0
                ? (Player.I.isScanning() ? Tr.t("Aún se está escaneando tu carpeta; ")
                : Tr.t("Tu biblioteca está vacía; ")) + Tr.t("las listas se guardaron y se rellenarán solas al terminar el escaneo.\n\n")
                : "";
        DotDialog d = new DotDialog(this, th).title(Tr.t("IMPORTACIÓN"))
                .message(warn + report + (rows.isEmpty() ? "" : Tr.t("\nNo encontradas: ") + rows.size()));
        if (!rows.isEmpty()) {
            d.button(Tr.t("COPIAR FALTANTES"), Lucent.GLASS, new Runnable() {
                @Override
                public void run() {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager)
                            getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("faltantes", missing));
                    Toast.makeText(MainActivity.this, Tr.t("Copiado"), Toast.LENGTH_SHORT).show();
                }
            });
            d.button(Tr.t("VER FALTANTES"), Lucent.ACCENT, new Runnable() {
                @Override
                public void run() {
                    showMissing(rows);
                }
            });
        } else {
            d.button("OK", Lucent.ACCENT, null);
        }
        d.show();
    }

    /** Lista de faltantes; al tocar una se abre su búsqueda en una tienda o en YouTube Music (en su propia app). */
    private void showMissing(final java.util.List<SpotifyImport.Row> rows) {
        if (rows.isEmpty()) {
            Toast.makeText(this, Tr.t("No falta ninguna"), Toast.LENGTH_SHORT).show();
            return;
        }
        int n = Math.min(rows.size(), 300);
        final String[] items = new String[n];
        for (int i = 0; i < n; i++) {
            items[i] = rows.get(i).toString();
        }
        new DotDialog(this, th).title(Tr.t("FALTANTES · ") + rows.size())
                .options(items, new DotMenu.Picked() {
                    @Override
                    public void onPick(int w) {
                        final String q = Uri.encode(items[w].replace(" - ", " "));
                        new DotDialog(MainActivity.this, th).title(items[w])
                                .options(new String[] {Tr.t("BUSCAR EN YOUTUBE MUSIC"), Tr.t("BUSCAR EN BANDCAMP"),
                                        Tr.t("BUSCAR EN QOBUZ")}, new DotMenu.Picked() {
                                    @Override
                                    public void onPick(int k) {
                                        String url = k == 0 ? "https://music.youtube.com/search?q=" + q
                                                : k == 1 ? "https://bandcamp.com/search?q=" + q
                                                : "https://www.qobuz.com/es-es/search?q=" + q;
                                        try {
                                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                                        } catch (RuntimeException e) {
                                            Toast.makeText(MainActivity.this, Tr.t("Sin navegador"), Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                }).button(Tr.t("CERRAR"), Lucent.GLASS, null).show();
                    }
                }).button(Tr.t("CERRAR"), Lucent.ACCENT, null).show();
    }

    private String displayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) {
                    return c.getString(i);
                }
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        String seg = uri.getLastPathSegment();
        return seg == null ? "AUDIO" : seg;
    }

    private TextView text(String s, float sp, int color, Typeface face) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(face);
        if (face == th.mono) {
            t.setLetterSpacing(0.04f);
            t.setLineSpacing(0, 1.25f);
        }
        return t;
    }

    // ------------------------------------------------------- automix (sabor personal)

    private volatile boolean automixCancel;

    /**
     * Analiza el BPM, la tonalidad y la energía de cada canción de la lista (lo que ya se sabe sale de la caché),
     * crea «Lista · AUTOMIX» en el orden de Automix y la pone a sonar con fundido cruzado.
     */
    private void automix(final String list) {
        final List<String> uris = new ArrayList<String>(Playlists.I.uris(list));
        if (uris.size() < 2) {
            Toast.makeText(this, Tr.t("La lista necesita al menos 2 canciones"), Toast.LENGTH_SHORT).show();
            return;
        }
        automixCancel = false;
        final DotDialog dlg = new DotDialog(this, th).title("AUTOMIX")
                .message(Tr.t("Analizando el tempo, la tonalidad y la energía de cada canción…"))
                .button(Tr.t("CANCELAR"), Lucent.GLASS, new Runnable() {
                    @Override
                    public void run() {
                        automixCancel = true;
                    }
                });
        dlg.show();
        final android.content.Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final android.content.SharedPreferences bp = app.getSharedPreferences("bpm", 0);
                final android.content.SharedPreferences kp = app.getSharedPreferences("key", 0);
                final android.content.SharedPreferences ep = app.getSharedPreferences("energy", 0);
                ArrayList<Automix.Item> items = new ArrayList<Automix.Item>();
                ArrayList<String> ok = new ArrayList<String>();
                for (int k = 0; k < uris.size() && !automixCancel; k++) {
                    final String u = uris.get(k);
                    final int done = k;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            status.setText("AUTOMIX · " + (done + 1) + " / " + uris.size());
                        }
                    });
                    double bpm = 0;
                    String bc = bp.getString(u, null);
                    if (bc != null) {
                        try {
                            String[] pz = bc.split("\\|");
                            bpm = Double.parseDouble(pz[0]) * Double.parseDouble(pz[2]);
                        } catch (RuntimeException ignored) {
                            bpm = 0;
                        }
                    }
                    int key = kp.getInt(u, -1);
                    float en = ep.getFloat(u, -1f);
                    if (bpm <= 0 || key < 0 || en < 0) {
                        try {
                            PcmData pcm = AudioLoader.load(app, Uri.parse(u));
                            if (bpm <= 0) {
                                double[] r = BpmDetect.detect(pcm);
                                if (r != null) {
                                    bpm = r[0];
                                    bp.edit().putString(u, r[0] + "|" + r[1] + "|1.0").apply();
                                }
                            }
                            if (key < 0) {
                                double[] r = KeyDetect.detect(pcm);
                                if (r != null) {
                                    key = (int) r[0];
                                    kp.edit().putInt(u, key).apply();
                                }
                            }
                            if (en < 0) {
                                en = (float) Automix.energy(pcm);
                                ep.edit().putFloat(u, en).apply();
                            }
                        } catch (Exception e) {
                            continue; // no se pudo leer: se queda fuera
                        }
                    }
                    items.add(new Automix.Item(bpm, key, en < 0 ? 0.5 : en));
                    ok.add(u);
                }
                if (automixCancel) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            refilter();
                        }
                    });
                    return;
                }
                List<Integer> order = Automix.order(items);
                final ArrayList<String> sorted = new ArrayList<String>();
                for (int i : order) {
                    sorted.add(ok.get(i));
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        dlg.dismiss();
                        String base = list.length() > 30 ? list.substring(0, 30).trim() : list;
                        String nm = base + " · AUTOMIX";
                        for (int n = 2; Playlists.I.find(nm) != null && n < 100; n++) {
                            nm = base + " · AUTOMIX " + n;
                        }
                        Playlists.I.create(nm);
                        Playlists.I.add(nm, sorted);
                        android.content.SharedPreferences sp = Lucent.prefs(MainActivity.this);
                        if (sp.getInt("crossfade", 0) == 0) {
                            // sin fundido no hay mezcla: se activa uno de 6 s (se puede cambiar en Ajustes → SONIDO)
                            sp.edit().putInt("crossfade", 6).apply();
                            Player.I.applyCrossfade();
                        }
                        tab = TAB_LIST;
                        listSel = nm;
                        refilter();
                        ArrayList<Integer> idx = new ArrayList<Integer>();
                        for (String u : sorted) {
                            Integer i = uriIndex.get(u);
                            if (i != null) {
                                idx.add(i);
                            }
                        }
                        if (!idx.isEmpty()) {
                            Player.I.setShuffle(false);
                            Player.I.playFrom(idx, 0);
                        }
                        Toast.makeText(MainActivity.this, Tr.t("Lista creada: ") + nm, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "automix").start();
    }
}
