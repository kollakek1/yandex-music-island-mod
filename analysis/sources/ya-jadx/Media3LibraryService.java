package com.yandex.music.shared.media.session.session;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.KeyEvent;
import androidx.media3.session.MediaLibraryService;
import com.connectsdk.service.webos.lgcast.screenmirroring.uibc.UibcKeyCode;
import defpackage.agl;
import defpackage.cr0;
import defpackage.cz2;
import defpackage.d230;
import defpackage.djl;
import defpackage.dom;
import defpackage.e020;
import defpackage.ed1;
import defpackage.el1;
import defpackage.eom;
import defpackage.fom;
import defpackage.g09;
import defpackage.hom;
import defpackage.ihl;
import defpackage.isa;
import defpackage.j09;
import defpackage.jdc;
import defpackage.jm60;
import defpackage.jr8;
import defpackage.jva;
import defpackage.k59;
import defpackage.khk;
import defpackage.l1n;
import defpackage.l6l;
import defpackage.m8l;
import defpackage.nnp;
import defpackage.nom;
import defpackage.nya;
import defpackage.oom;
import defpackage.oux;
import defpackage.plj;
import defpackage.pva;
import defpackage.q0n;
import defpackage.q1n;
import defpackage.qwm;
import defpackage.qwx;
import defpackage.r1n;
import defpackage.rjs;
import defpackage.s1n;
import defpackage.t1n;
import defpackage.t550;
import defpackage.tjs;
import defpackage.twm;
import defpackage.u0n;
import defpackage.uef;
import defpackage.ujs;
import defpackage.v1n;
import defpackage.vca0;
import defpackage.ve00;
import defpackage.vz8;
import defpackage.wom;
import defpackage.xks;
import defpackage.xuo;
import defpackage.y03;
import defpackage.y0y;
import defpackage.y1n;
import defpackage.yho;
import defpackage.yqp;
import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;
import kotlin.Metadata;
import kotlin.coroutines.Continuation;
import kotlin.jvm.internal.Intrinsics;

/* JADX INFO: loaded from: classes.dex */
public final class Media3LibraryService extends MediaLibraryService {
    public static final dom l = new dom();
    public static final int[] m = {126, 85, 79};
    public static volatile fom n;
    public l1n h;
    public fom i;
    public final jr8 j = g09.I(vz8.b());
    public volatile boolean k;

    /* JADX INFO: loaded from: classes2.dex */
    @Metadata(d1 = {"\u0000\u000e\n\u0002\u0018\u0002\n\u0002\u0018\u0002\n\u0002\u0018\u0002\n\u0000\u0018\u00002\u00060\u0001j\u0002`\u0002¨\u0006\u0003"}, d2 = {"Lcom/yandex/music/shared/media/session/session/Media3LibraryService$MusicBackgroundServiceStartNotAllowedException;", "Ljava/lang/IllegalStateException;", "Lkotlin/IllegalStateException;", "shared-media-session-ui-logic"}, k = 1, mv = {2, 3, 0}, xi = UibcKeyCode.TV_KEYCODE_0)
    public static final class MusicBackgroundServiceStartNotAllowedException extends IllegalStateException {
        public MusicBackgroundServiceStartNotAllowedException() {
            super("Start foreground playback not allowed");
        }
    }

    @Override // androidx.media3.session.MediaSessionService
    public final void g(twm twmVar, boolean z) {
        twmVar.getClass();
        if (g09.h0(this.j)) {
            l1n l1nVar = this.h;
            if (l1nVar == null) {
                Intrinsics.j("serviceComponent");
                throw null;
            }
            if (((oom) l1nVar.p.b) == oom.b) {
                n().a.m(null, Boolean.FALSE);
                stopForeground(1);
                return;
            }
            if (l1nVar == null) {
                Intrinsics.j("serviceComponent");
                throw null;
            }
            ujs ujsVar = (ujs) ((xks) l1nVar.j.getValue()).d.getValue();
            djl.a(3, "Media3LibraryService", "onUpdateNotification(startInForegroundRequired=" + z + "), playbackState.type=" + xuo.h(ujsVar), null);
            n().a.m(null, Boolean.valueOf(z));
            if (ujsVar instanceof rjs) {
                l1n l1nVar2 = this.h;
                if (l1nVar2 == null) {
                    Intrinsics.j("serviceComponent");
                    throw null;
                }
                ((r1n) l1nVar2.l.getValue()).getClass();
            }
            super.g(twmVar, z);
        }
    }

    @Override // androidx.media3.session.MediaLibraryService, androidx.media3.session.MediaSessionService
    /* JADX INFO: renamed from: k */
    public final twm f(u0n u0nVar) {
        if (g09.h0(this.j) && this.h != null && this.k) {
            return o().a(this);
        }
        return null;
    }

    public final q1n l() {
        l1n l1nVar = this.h;
        if (l1nVar != null) {
            return (q1n) l1nVar.o.getValue();
        }
        Intrinsics.j("serviceComponent");
        throw null;
    }

    public final s1n m() {
        l1n l1nVar = this.h;
        if (l1nVar != null) {
            return (s1n) l1nVar.m.getValue();
        }
        Intrinsics.j("serviceComponent");
        throw null;
    }

    public final q0n n() {
        l1n l1nVar = this.h;
        if (l1nVar != null) {
            return (q0n) l1nVar.n.getValue();
        }
        Intrinsics.j("serviceComponent");
        throw null;
    }

    public final wom o() {
        l1n l1nVar = this.h;
        if (l1nVar != null) {
            return (wom) l1nVar.h.getValue();
        }
        Intrinsics.j("serviceComponent");
        throw null;
    }

    @Override // androidx.media3.session.MediaSessionService, android.app.Service
    public final void onCreate() {
        Continuation continuation = null;
        djl.a(3, "Media3LibraryService", "onCreate()", null);
        super.onCreate();
        fom fomVar = n;
        if (fomVar == null) {
            stopSelf();
            return;
        }
        this.i = fomVar;
        getApplicationContext().getClass();
        this.h = jva.B(fomVar);
        q1n q1nVarL = l();
        q1nVarL.getClass();
        yho.a = true;
        ((oux) q1nVarL.b.getValue()).a();
        l1n l1nVar = this.h;
        if (l1nVar == null) {
            Intrinsics.j("serviceComponent");
            throw null;
        }
        v1n v1nVar = (v1n) l1nVar.i.getValue();
        m8l m8lVar = new m8l((Object) v1nVar, (byte) 7);
        v1nVar.getClass();
        nnp nnpVar = nnp.d;
        y0y y0yVar = new y0y(this, m8lVar);
        y0yVar.c();
        j(y0yVar);
        a aVar = new a(this);
        synchronized (this.a) {
            this.f = aVar;
        }
        vca0.w(this.j, null, j09.d, new eom(this, continuation, (byte) 0), 1);
        if (this.i != null) {
            return;
        }
        Intrinsics.j("componentConfiguration");
        throw null;
    }

    @Override // androidx.media3.session.MediaSessionService, android.app.Service
    public final void onDestroy() {
        ve00 ve00Var;
        jr8 jr8Var;
        djl.a(3, "Media3LibraryService", "onDestroy()", null);
        g09.Q(this.j, null);
        if (this.h != null) {
            ((oux) l().b.getValue()).b();
            if (this.k) {
                wom womVarO = o();
                if (this.i == null) {
                    Intrinsics.j("componentConfiguration");
                    throw null;
                }
                djl.a(3, "MediaSession3Wrapper", "stop(librarySession=" + womVarO.m + ")", null);
                ((qwx) womVarO.k.getValue()).a(null);
                womVarO.b.b = null;
                e020 e020Var = womVarO.o;
                if (e020Var != null) {
                    e020Var.h(null);
                }
                womVarO.o = null;
                jr8 jr8Var2 = womVarO.n;
                if (jr8Var2 != null) {
                    g09.Q(jr8Var2, null);
                }
                womVarO.n = null;
                if (womVarO.p) {
                    t1n t1nVar = (t1n) womVarO.g.getValue();
                    if (t1nVar != null && (jr8Var = (ve00Var = t1nVar.a).e) != null) {
                        g09.Q(jr8Var, null);
                        ve00Var.e = null;
                        ((ed1) ve00Var.d.getValue()).getClass();
                        y03 y03VarB = ve00Var.b();
                        cr0 cr0Var = (cr0) y03VarB.i.getValue();
                        ConcurrentHashMap concurrentHashMap = cr0Var.k;
                        Collection<plj> collectionValues = concurrentHashMap.values();
                        collectionValues.getClass();
                        for (plj pljVar : collectionValues) {
                            pljVar.getClass();
                            pljVar.h(null);
                        }
                        concurrentHashMap.clear();
                        jr8 jr8Var3 = cr0Var.d;
                        if (jr8Var3 != null) {
                            g09.Q(jr8Var3, null);
                        }
                        cr0Var.d = null;
                        cz2 cz2Var = y03VarB.c;
                        cz2Var.a.clear();
                        cz2Var.b.clear();
                        cz2Var.c.clear();
                        cz2Var.d.clear();
                        cz2Var.e.clear();
                        cz2Var.f.clear();
                    }
                    womVarO.p = false;
                }
                twm twmVar = womVarO.m;
                womVarO.m = null;
                if (twmVar != null) {
                    twmVar.k();
                    twmVar.f().a();
                }
                if (twmVar == null) {
                    ihl.z("Tries to destroy media session3 when it's not initialized yet", "MediaSession3Wrapper");
                }
                qwm qwmVar = womVarO.q;
                if (qwmVar != null) {
                    qwmVar.g();
                }
                womVarO.q = null;
            }
            synchronized (this.a) {
                this.f = null;
            }
            l().getClass();
        } else {
            synchronized (this.a) {
                this.f = null;
            }
        }
        super.onDestroy();
    }

    @Override // androidx.media3.session.MediaSessionService, android.app.Service
    public final int onStartCommand(Intent intent, int i, int i2) {
        KeyEvent keyEvent;
        if (this.i == null) {
            stopSelf(i2);
            return 2;
        }
        if (this.h == null) {
            stopSelf(i2);
            return 2;
        }
        byte b = 1;
        Continuation continuation = null;
        if (Build.VERSION.SDK_INT >= 26 && intent != null && intent.getBooleanExtra("com.yandex.music.shared.media.session.extra.FOREGROUND_BOOTSTRAP", false)) {
            l1n l1nVar = this.h;
            if (l1nVar == null) {
                Intrinsics.j("serviceComponent");
                throw null;
            }
            l1nVar.p.getClass();
            djl.a(6, "Media3LibraryService", "Foreground bootstrap notification provider is not configured", null);
            stopSelf(i2);
            return 2;
        }
        if (this.k) {
            if (Intrinsics.e(intent != null ? intent.getAction() : null, "android.intent.action.MEDIA_BUTTON") && (keyEvent = (KeyEvent) k59.a0(intent, "android.intent.extra.KEY_EVENT", KeyEvent.class)) != null && keyEvent.getAction() == 0) {
                if (el1.w(keyEvent.getKeyCode(), m)) {
                    l1n l1nVar2 = this.h;
                    if (l1nVar2 == null) {
                        Intrinsics.j("serviceComponent");
                        throw null;
                    }
                    ((r1n) l1nVar2.l.getValue()).getClass();
                    d230 d230Var = hom.e;
                    if (agl.t()) {
                        p();
                    } else if (p()) {
                        vca0.w(this.j, null, null, new eom(this, continuation, b), 3);
                    }
                }
            }
        }
        super.onStartCommand(intent, i, i2);
        l1n l1nVar3 = this.h;
        if (l1nVar3 == null) {
            Intrinsics.j("serviceComponent");
            throw null;
        }
        ((r1n) l1nVar3.l.getValue()).getClass();
        pva pvaVar = pva.b;
        t550 t550VarM = yqp.m(uef.class);
        jm60 jm60Var = pvaVar.a;
        jm60Var.getClass();
        return ((nom) ((uef) jm60Var.s(t550VarM)).b(nom.class)).e() ? 2 : 1;
    }

    public final boolean p() {
        l1n l1nVar = this.h;
        if (l1nVar == null) {
            Intrinsics.j("serviceComponent");
            throw null;
        }
        if (((xks) l1nVar.j.getValue()).d.getValue() instanceof tjs) {
            return false;
        }
        Integer numG = nya.G(this);
        if (numG != null && numG.intValue() == 100) {
            return false;
        }
        l1n l1nVar2 = this.h;
        if (l1nVar2 == null) {
            Intrinsics.j("serviceComponent");
            throw null;
        }
        ((y1n) l1nVar2.k.getValue()).getClass();
        jdc jdcVar = new jdc((byte) 23);
        Context applicationContext = getApplicationContext();
        applicationContext.getClass();
        isa.M(this, 16, jdcVar.l(applicationContext), new khk(this, (byte) 27));
        return true;
    }

    @Override // android.content.ContextWrapper, android.content.Context
    public final ComponentName startForegroundService(Intent intent) {
        if (!g09.h0(this.j)) {
            djl.a(3, "Media3LibraryService", "Ignoring foreground service start for an inactive service", null);
            return null;
        }
        try {
            return super.startForegroundService(intent);
        } catch (IllegalStateException e) {
            if (Build.VERSION.SDK_INT < 31 || !l6l.h(e)) {
                throw e;
            }
            m().a(e);
            n().a.m(null, Boolean.FALSE);
            return null;
        }
    }
}
