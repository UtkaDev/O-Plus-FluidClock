package dev.utka.fluidclock;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.graphics.*;
import android.provider.Settings;
import android.util.Log;
import android.view.*;
import android.widget.*;
import android.transition.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import io.github.libxposed.api.XposedModule;

public final class FluidClock extends XposedModule {
    static final String TAG="FluidClock", KEY="utka_fluid_clock_v1";
    static int state(Context c) {
        return Settings.System.getInt(c.getContentResolver(),KEY,13);
    }
    @Override public void onPackageReady(PackageReadyParam p) {
        try {
            log(Log.WARN,TAG,"Ready "+p.getPackageName()); ClassLoader l=p.getClassLoader();
            if ("com.oplus.wallpapers".equals(p.getPackageName())) {
                trackGlass();
                Class<?> panel=l.loadClass("com.oplus.wallpapers.business.themeedit.edit.filter.WallpaperStylePanel");
                var field=panel.getDeclaredField("localView"); field.setAccessible(true);
                hook(panel.getDeclaredMethod("initView",View.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain->{
                    Object result=chain.proceed();
                    try {
                        View root=(View)field.get(chain.getThisObject());
                        if(root!=null && root.findViewWithTag(TAG)==null)new Controls(root,chain.getThisObject());
                    }
                    catch(Exception | LinkageError e){ Log.e(TAG,"Panel",e); }
                    return result;
                });
            }
            if ("com.android.systemui".equals(p.getPackageName())) installShade(l);
        } catch(Exception | LinkageError e){log(Log.ERROR,TAG,"Registration",e);}
    }

    // Bit 3 is the original switch. Bits 0..2 retain the legacy intensity.
    static final int[] DEFAULTS={5,2,3,5,2,2,2,2};
    static final String[] EN={"Strength","Radius","Blur height","Transparency","Fade start","Softness","AOD transition","Wake up"};
    static final String[] TITLES={"Сила","Радиус","Высота зоны","Прозрачность",
            "Начало затухания","Плавность","Переход на AOD","Пробуждение"};
    static int[] decode(int raw){
        int[] values=DEFAULTS.clone();
        values[0]=Math.min(5,raw&7);
        if((raw&(1<<29))!=0)
            for(int i=1;i<values.length;i++)values[i]=Math.min(5,(raw>>(1+3*i))&7);
        return values;
    }
    static int encode(boolean enabled,int[] values){
        int raw=(1<<29)|(enabled?8:0)|values[0];
        for(int i=1;i<values.length;i++)raw|=values[i]<<(1+3*i);
        return raw;
    }
    static int duration(int i,int value){return (i==6?160:240)+80*value;}
    final class Controls {
        final Object panel;
        boolean russian(){return "ru".equals(c.getResources().getConfiguration().getLocales().get(0).getLanguage());}
        View preview;
        final Runnable update=()->previewClock(-1);
        View findClock(View v,int id){
            if(v.getVisibility()!=View.VISIBLE || v.getAlpha()<=0)return null;
            if(v.getId()==id){
                Rect visible=new Rect();
                int center=v.getRootView().getWidth()/2;
                if(v.getGlobalVisibleRect(visible) && visible.left<center && visible.right>center)return v;
            }
            if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
                View found=findClock(group.getChildAt(i),id);
                if(found!=null)return found;
            }
            return null;
        }
        View decor(){
            android.content.Context ctx=c;
            while(ctx instanceof android.content.ContextWrapper wrapper){
                if(ctx instanceof android.app.Activity activity)return activity.getWindow().getDecorView();
                ctx=wrapper.getBaseContext();
            }
            try{
                android.app.Activity activity=(android.app.Activity)panel.getClass().getMethod("getActivity").invoke(panel);
                if(activity!=null)return activity.getWindow().getDecorView();
            }catch(ReflectiveOperationException ignored){}
            return toggle.getRootView();
        }
        void previewClock(int timing){
            if(!toggle.isAttachedToWindow())return;
            try{
                if(preview==null || !preview.isShown())preview=findClock(decor(),id("layer_clock"));
                if(preview==null)return;
                root=preview;
                if(transitionAnimator!=null)transitionAnimator.cancel();
                options=decode(previous);
                strength=(previous&8)!=0?options[0]:0;
                doze=0;amount=-1;
                refresh();
                if(timing>=6 && strength>0 && !digits.isEmpty()){
                    boolean sleep=timing==6;
                    transitionAnimator=sleep?ValueAnimator.ofFloat(0,1,0):ValueAnimator.ofFloat(1,0);
                    transitionAnimator.setDuration(duration(timing,options[timing])*(sleep?2:1));
                    transitionAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
                    transitionAnimator.addUpdateListener(a->{
                        float t=(float)a.getAnimatedValue();
                        render(strength/5f*(1-t*t*(3-2*t)));
                    });
                    transitionAnimator.start();
                }
            }catch(RuntimeException | LinkageError e){Log.e(TAG,"Preview",e);}
        }
        void stopPreview(){
            toggle.removeCallbacks(update);
            if(preview!=null && root==preview){
                if(transitionAnimator!=null)transitionAnimator.cancel();
                transitionAnimator=null;
                render(0);digits.clear();root=null;
            }
            preview=null;
        }
        final Context c;
        final ProgressBar[] bars=new ProgressBar[DEFAULTS.length];
        final TextView[] titles=new TextView[DEFAULTS.length];
        final CompoundButton toggle;
        final LinearLayout details;
        boolean binding;
        int previous;
        void isolate(View v) {
            v.setSaveEnabled(false);
            if(v.getId()!=View.NO_ID)v.setId(View.generateViewId());
            if(v instanceof ViewGroup g)for(int n=0;n<g.getChildCount();n++)isolate(g.getChildAt(n));
        }
        int id(String name){return c.getResources().getIdentifier(name,"id","com.oplus.wallpapers");}
        View take(View source,String name){
            View v=source.findViewById(id(name));
            ((ViewGroup)v.getParent()).removeView(v);
            return v;
        }
        // Preserve the panel's own COUI listener. Never replace a newer listener
        // installed by the editor while closing the sheet.
        static final class ProgressWatch {
            private final ProgressBar bar;
            private final java.lang.reflect.Field field;
            private final Object original,wrapper;

            ProgressWatch(ProgressBar bar,Runnable update) throws ReflectiveOperationException {
                this.bar=bar;
                Class<?> core=bar.getClass().getClassLoader().loadClass(
                        "com.coui.appcompat.seekbar.core.COUISeekBarCore");
                // Kotlin metadata names differ from the actual fields in release APKs.
                java.lang.reflect.Field match=null;
                for(var candidate:core.getDeclaredFields()){
                    if(java.lang.reflect.Modifier.isStatic(candidate.getModifiers())
                            || !candidate.getType().isInterface())continue;
                    for(var m:candidate.getType().getDeclaredMethods()){
                        if(m.getReturnType()!=void.class ||
                                !java.util.Arrays.equals(m.getParameterTypes(),
                                new Class<?>[]{core,int.class,boolean.class}))continue;
                        if(match!=null && !match.equals(candidate))
                            throw new NoSuchFieldException("Ambiguous COUI listener");
                        match=candidate;
                    }
                }
                if(match==null)throw new NoSuchFieldException("COUI progress listener");
                field=match;
                field.setAccessible(true);
                original=field.get(bar);
                Class<?> listener=field.getType();
                wrapper=java.lang.reflect.Proxy.newProxyInstance(listener.getClassLoader(),
                        new Class<?>[]{listener},(proxy,method,args)->{
                    if(method.getDeclaringClass()==Object.class) {
                        return switch(method.getName()){
                            case "equals" -> proxy==args[0];
                            case "hashCode" -> System.identityHashCode(proxy);
                            default -> TAG;
                        };
                    }
                    Object result=null;
                    try {
                        if(original!=null)result=method.invoke(original,args);
                    } catch(java.lang.reflect.InvocationTargetException e){throw e.getCause();}
                    if(method.getParameterCount()==3 || method.getParameterCount()==1) update.run();
                    return result;
                });
                field.set(bar,wrapper);
            }
            void close(){
                try {if(field.get(bar)==wrapper)field.set(bar,original);}
                catch(IllegalAccessException | RuntimeException e){Log.w(TAG,"Restore seek listener",e);}
            }
        }

        // Draw the live row above the sheet without reparenting it. COUI keeps
        // the original touch target, scroll coordinates and progress listener.
        final class FocusRow extends View {
            final View source,sheet; final ViewGroup host;
            final float sheetAlpha,rowAlpha,toolsAlpha;
            final View tools;
            final int[] pos=new int[2],origin=new int[2];
            ValueAnimator fade;
            boolean returning;
            FocusRow(View source,View sheet){
                super(source.getContext());
                this.source=source;
                this.sheet=sheet;
                host=(ViewGroup)sheet.getRootView();
                tools=decor().findViewById(id("theme_edit_utils"));
                toolsAlpha=tools==null?0:tools.getAlpha();
                sheetAlpha=sheet.getAlpha();
                rowAlpha=source.getAlpha();
                setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            void show(){
                layout(0,0,host.getWidth(),host.getHeight());
                host.getOverlay().add(this);
                source.setAlpha(0f);
                animateSheet(false);
            }
            @Override protected void onDraw(Canvas canvas){
                if(!source.isAttachedToWindow())return;
                source.getLocationInWindow(pos);
                host.getLocationInWindow(origin);
                int save=canvas.save();
                try{
                    canvas.translate(pos[0]-origin[0],pos[1]-origin[1]);
                    source.draw(canvas);
                }finally{canvas.restoreToCount(save);}
                if(focus==this)postInvalidateOnAnimation();
            }
            void animateSheet(boolean back){
                if(fade!=null)fade.cancel();
                returning=back;
                fade=ValueAnimator.ofFloat(sheet.getAlpha(),back?sheetAlpha:0f);
                fade.setDuration(back?160:120);
                fade.addUpdateListener(a->{
                    if(focus!=this)return;
                    float alpha=(float)a.getAnimatedValue();
                    sheet.setAlpha(alpha);
                    if(tools!=null && sheetAlpha>0)tools.setAlpha(toolsAlpha*alpha/sheetAlpha);
                });
                if(back)fade.addListener(new android.animation.AnimatorListenerAdapter(){
                    boolean cancelled;
                    @Override public void onAnimationCancel(android.animation.Animator a){cancelled=true;}
                    @Override public void onAnimationEnd(android.animation.Animator a){
                        if(!cancelled && focus==FocusRow.this)restore();
                    }
                });
                fade.start();
            }
            void restore(){
                focus=null;
                if(fade!=null)fade.cancel();
                sheet.setAlpha(sheetAlpha);
                if(tools!=null)tools.setAlpha(toolsAlpha);
                source.setAlpha(rowAlpha);
                host.getOverlay().remove(this);
            }
        }
        FocusRow focus;
        void bindFocus(ProgressBar bar,View row){
            bar.setOnTouchListener((v,e)->{
                try{
                    switch(e.getActionMasked()){
                        case MotionEvent.ACTION_DOWN -> {
                            if(!v.isEnabled() || !v.isShown())break;
                            if(focus!=null && focus.source==row){focus.animateSheet(false);break;}
                            if(focus!=null)focus.restore();
                            View sheet=v.getRootView().findViewById(id("design_bottom_sheet"));
                            if(sheet!=null && sheet.isShown()){
                                focus=new FocusRow(row,sheet);
                                focus.show();
                            }
                        }
                        case MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                            if(focus!=null && focus.source==row && !focus.returning)focus.animateSheet(true);
                        }
                    }
                }catch(RuntimeException error){
                    if(focus!=null)focus.restore();
                    Log.w(TAG,"Slider focus",error);
                }
                return false;
            });
        }

        Controls(View root,Object panel) throws ReflectiveOperationException{
            this.panel=panel;
            c=root.getContext();
            View ref=root.findViewById(id("layout_enlarge_wallpaper_switch_set"));
            LinearLayout parent=(LinearLayout)ref.getParent();
            int layout=c.getResources().getIdentifier("wallpaper_style_panel","layout","com.oplus.wallpapers");
            LayoutInflater inflater=LayoutInflater.from(c);
            View template=inflater.inflate(layout,null);
            View divider=take(template,"enlarge_wallpaper_switch_divider");
            View row=take(template,"layout_enlarge_wallpaper_switch_set");
            toggle=row.findViewById(id("enlarge_wallpaper_switch"));
            TextView label=(TextView)((ViewGroup)row).getChildAt(0);
            label.setText("Fluid Clock");
            isolate(row);isolate(divider);row.setTag(TAG);
            row.setVisibility(View.VISIBLE);divider.setVisibility(View.VISIBLE);
            var lp=new LinearLayout.LayoutParams((LinearLayout.LayoutParams)ref.getLayoutParams());
            details=new LinearLayout(c);
            details.setOrientation(LinearLayout.VERTICAL);
            int raw=state(c);
            int[] values=decode(raw);
            previous=encode((raw&8)!=0,values);
            toggle.setChecked((raw&8)!=0);
            for(int i=0;i<bars.length;i++){
                View slider=take(i==0?template:inflater.inflate(layout,null),"blur_main_layout");
                bars[i]=slider.findViewById(id("blur_seekbar_widget"));
                titles[i]=slider.findViewById(id("blur_title"));
                isolate(slider);
                bars[i].setMax(5);
                bars[i].setProgress(values[i]);
                caption(i,values[i]);
                new ProgressWatch(bars[i],this::save);
                bindFocus(bars[i],slider);
                var slp=new LinearLayout.LayoutParams(-1,-2);
                slp.topMargin=lp.topMargin;
                details.addView(slider,slp);
            }
            View reset=take(inflater.inflate(layout,null),"layout_enlarge_wallpaper_switch_set");
            ((ViewGroup)reset).removeView(reset.findViewById(id("enlarge_wallpaper_switch")));
            TextView resetText=(TextView)((ViewGroup)reset).getChildAt(0);
            resetText.setText(russian()?"Сбросить настройки Fluid Clock":"Reset Fluid Clock");
            isolate(reset);reset.setVisibility(View.VISIBLE);
            reset.setOnClickListener(v->{
                binding=true;
                try{for(int i=0;i<bars.length;i++)bars[i].setProgress(DEFAULTS[i]);}
                finally{binding=false;}
                save();
            });
            details.addView(reset,new LinearLayout.LayoutParams(lp));
            details.setVisibility(View.GONE);
            row.setOnClickListener(v->toggle.toggle());
            toggle.setOnCheckedChangeListener((v,on)->{
                TransitionManager.beginDelayedTransition(parent,new Fade().addTarget(details).setDuration(180));
                details.setVisibility(on?View.VISIBLE:View.GONE);
                save();
                if(on)bars[0].postDelayed(()->bars[0].requestRectangleOnScreen(
                    new Rect(0,0,bars[0].getWidth(),bars[0].getHeight()),false),200);
            });
            int index=parent.indexOfChild(ref)+1;
            parent.addView(divider,index++,new LinearLayout.LayoutParams((LinearLayout.LayoutParams)
                    root.findViewById(id("enlarge_wallpaper_switch_divider")).getLayoutParams()));
            parent.addView(row,index++,lp);
            parent.addView(details,index,new LinearLayout.LayoutParams(-1,-2));
            // Measure the native sheet with the switch only. Expand inside its scroll viewport.
            parent.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                public void onViewAttachedToWindow(View v){
                    v.post(()->{
                        if(!v.isAttachedToWindow())return;
                        if(v.getParent() instanceof View scroll && scroll.getHeight()>0){
                            var params=scroll.getLayoutParams();
                            params.height=scroll.getHeight();
                            scroll.setLayoutParams(params);
                        }
                        details.setVisibility(toggle.isChecked()?View.VISIBLE:View.GONE);
                        toggle.postOnAnimation(update);
                    });
                }
                public void onViewDetachedFromWindow(View v){if(focus!=null)focus.restore();stopPreview();details.setVisibility(View.GONE);}
            });
        }
        void caption(int i,int n){
            String value=switch(i){
                case 1 -> (50+n*25)+"%";
                case 2 -> (65+7*n)+"%";
                case 4 -> (11+10*n)+"%";
                case 6,7 -> duration(i,n)+(russian()?" мс":" ms");
                default -> n*20+"%";
            };
            titles[i].setText((russian()?TITLES:EN)[i]+" · "+value);
            bars[i].setContentDescription((russian()?TITLES:EN)[i]+", "+value);
        }
        void save(){
            if(binding)return;
            int[] values=new int[bars.length];
            for(int i=0;i<bars.length;i++){
                values[i]=bars[i].getProgress();
                caption(i,values[i]);
            }
            int next=encode(toggle.isChecked(),values);
            if(next==previous)return;
            try{
                if(Settings.System.putInt(c.getContentResolver(),KEY,next)){
                    int[] before=decode(previous);
                    previous=next;
                    previewClock(before[6]!=values[6]?6:before[7]!=values[7]?7:-1);
                    return;
                }
            }catch(RuntimeException error){Log.e(TAG,"Save",error);}
            Toast.makeText(c,russian()?"Не удалось сохранить Fluid Clock":"Could not save Fluid Clock",Toast.LENGTH_SHORT).show();
        }
    }

    // Two separable Gaussian passes. Accumulate premultiplied RGBA and split attenuation across the passes.
    static final String SOURCE="""
        uniform shader pixels;
        uniform float2 axis;
        uniform float4 bounds;
        uniform float level;
        uniform float4 profile;
        uniform float curve;
        half4 main(float2 p) {
            half4 src=pixels.eval(p);
            float y=(p.y-bounds.y)/bounds.w;
            // The native transition can extend the glyph past its layout box.
            // Continue the terminal blur and opacity instead of revealing raw pixels.
            float maxSigma=level*profile.y*min(15.0,bounds.w*0.017);
            if(y<=profile.x || p.x<bounds.x || p.x>bounds.z) return src;
            float t=pow(smoothstep(profile.x,1.0,y),curve);
            float sigma=t*maxSigma;
            float4 color=float4(src);
            if(sigma>0.01){
                float norm=1.0;
                for(int i=1;i<=20;i++){
                    float x=float(i)*0.15;
                    float w=exp(-0.5*x*x);
                    float2 d=axis*(sigma*x);
                    float2 a=p-d,b=p+d;
                    color+=float4(pixels.eval(a))*w;
                    color+=float4(pixels.eval(b))*w;
                    norm+=2.0*w;
                }
                color/=norm;
            }
            float fade=smoothstep(profile.z,1.0,y);
            float gain=1.0-level*profile.w*fade;
            return half4(color*gain);
        }
        """;
    Handler main;
    final java.util.ArrayList<View> digits=new java.util.ArrayList<>();
    View root;
    float doze=-1;
    float amount;
    int strength;
    int[] options=DEFAULTS.clone();

    RuntimeShader horizontal,vertical;
    final Rect box=new Rect(), previousBox=new Rect();
    RenderEffect filter(){
        if(horizontal==null){
            horizontal=new RuntimeShader(SOURCE);
            vertical=new RuntimeShader(SOURCE);
            horizontal.setFloatUniform("axis",1f,0f);
            vertical.setFloatUniform("axis",0f,1f);
        }
        for(RuntimeShader shader:new RuntimeShader[]{horizontal,vertical}){
            shader.setFloatUniform("bounds",box.left-90,box.top,box.right+90,box.height());

            shader.setFloatUniform("level",amount);
            shader.setFloatUniform("profile",0.35f-0.07f*options[2],0.5f+0.25f*options[1],
                    0.11f+0.1f*options[4],options[3]/5f);
            shader.setFloatUniform("curve",1.5f-0.25f*options[5]);
        }
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(vertical,"pixels"),
                RenderEffect.createRuntimeShaderEffect(horizontal,"pixels"));
    }
    // The glass renderer replaces its effect as wallpaper colors animate.
    // Always compose with the latest original, never a previous composition.
    final java.util.WeakHashMap<View,RenderEffect> original=new java.util.WeakHashMap<>();
    boolean applying;
    RenderEffect current;
    RenderEffect compose(RenderEffect base){
        return current==null?base:base==null?current:RenderEffect.createChainEffect(current,base);
    }
    void assign(View v,boolean active){
        applying=true;
        try{
            RenderEffect base=original.get(v);
            v.setRenderEffect(active?compose(base):base);
        }finally{applying=false;}
    }
    void trackGlass()throws Exception{
        hook(View.class.getDeclaredMethod("setRenderEffect",RenderEffect.class))
            .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain->{
                View v=(View)chain.getThisObject();
                if(applying || Looper.myLooper()!=Looper.getMainLooper() ||
                   !v.getClass().getName().equals("com.oplus.keyguard.clock.digital.widget.MyCustomizedFrameLayout"))
                    return chain.proceed();
                RenderEffect base=(RenderEffect)chain.getArgs().get(0);
                original.put(v,base);
                if(current!=null && digits.contains(v))
                    return chain.proceed(new Object[]{compose(base)});
                return chain.proceed();
            });
    }
    void render(float value){
        amount=value;
        try{
            current=value>0 && !digits.isEmpty()?filter():null;
            for(View v:digits)assign(v,true);
        }catch(RuntimeException | LinkageError error){
            current=null;for(View v:digits)assign(v,false);
            digits.clear();
            log(Log.ERROR,TAG,"Clock filter",error);
        }
    }
    void collect(View view){
        if(!(view instanceof ViewGroup g))return;
        if(g.getVisibility()==View.GONE)return;
        if(g.getClass().getName().equals("com.oplus.keyguard.clock.digital.ui.view.ClockTimeView")){
            Rect area=new Rect();
            int count=0;
            for(int i=0;i<g.getChildCount();i++){
                if(!(g.getChildAt(i) instanceof ViewGroup container))continue;
                for(int j=0;j<container.getChildCount();j++){
                    if(!(container.getChildAt(j) instanceof ViewGroup cell) ||
                        !cell.getClass().getName().endsWith(".DigitalTimeView") || cell.getHeight()==0)continue;
                    for(int k=0;k<cell.getChildCount();k++){
                        if(!(cell.getChildAt(k) instanceof TextView text))continue;
                        CharSequence s=text.getText();
                        if(s==null || s.length()!=1)continue;
                        Rect r=new Rect(0,0,cell.getWidth(),cell.getHeight());
                        g.offsetDescendantRectToMyCoords(cell,r);
                        if(Character.isDigit(s.charAt(0))){area.union(r);count++;}
                        else if(s.charAt(0)==':')area.union(r);
                        break;
                    }
                }
            }
            if(count>=3 && !area.isEmpty() && g.getVisibility()==View.VISIBLE){
                if(digits.isEmpty()){box.set(area);}
                if(!digits.isEmpty())return;
                // Use the glass compositor above the time wrapper, never ClockViewRoot's wallpaper and depth siblings.
                if(g.getParent() instanceof ViewGroup frame && frame.getChildCount()==1){
                    frame.offsetDescendantRectToMyCoords(g,box);
                    if(frame.getParent() instanceof ViewGroup group){
                        group.offsetDescendantRectToMyCoords(frame,box);
                        digits.add(group);
                    }
                }
            }
            return;
        }
        for(int i=0;i<g.getChildCount();i++)collect(g.getChildAt(i));
    }
    void refresh(){
        if(root==null)return;
        previousBox.set(box);
        var old=new java.util.ArrayList<>(digits);
        digits.clear();
        if(strength>0)collect(root);
        if(strength>0 && digits.isEmpty() && !old.isEmpty() && old.get(0).isAttachedToWindow()){
            // A zero-size intermediate layout must not flash the unfiltered clock.
            digits.addAll(old);
            box.set(previousBox);
            geometryDirty=true;
        }
        for(View v:old)if(!digits.contains(v))assign(v,false);
        float next=strength/5f*(1f-doze);
        if(next!=amount || !old.equals(digits) || !previousBox.equals(box))render(next);
    }
    ValueAnimator transitionAnimator;
    float destination;
    static final String[] AOD_KEYS={"Setting_AodEnable","Setting_AodSwitchEnable","Setting_AodState"};
    boolean hasAodClock(){
        var resolver=root.getContext().getContentResolver();
        int mode=Settings.Secure.getInt(resolver,AOD_KEYS[2],-1);
        panoramic=mode==2;
        return Settings.Secure.getInt(resolver,AOD_KEYS[0],0)==1
            && Settings.Secure.getInt(resolver,AOD_KEYS[1],1)==1
            && (mode==1 || mode==2);
    }
    long detachedAt;
    float phase;
    long frameTime;
    boolean aod, panoramic;
    java.lang.ref.WeakReference<Object> oneShot;
    java.lang.reflect.Method getShot,finishShot;
    boolean releaseInterruptedLock(){
        Object owner=oneShot==null?null:oneShot.get();
        if(owner==null)return false;
        try{
            if(!"LOCK_ANIM_LAUNCHER".equals(String.valueOf(getShot.invoke(owner))))return false;
            // ColorOS has a synchronized handoff for a lock animation interrupted
            // by the notification center. Reuse it only for the same surface state.
            finishShot.invoke(owner,"OnOrGoingOrLeavingNtfCenter");
            return true;
        }catch(ReflectiveOperationException | RuntimeException e){log(Log.WARN,TAG,"Handoff",e);return false;}
    }
    void syncPower(){
        if(root!=null)animateClock(!root.getContext().getSystemService(PowerManager.class).isInteractive());
    }
    void animateClock(boolean sleep){
        if(root==null)return;
        float target=aod && sleep?1f:0f;
        if(destination!=target || frameTime==0){
            destination=target;
            frameTime=android.os.SystemClock.uptimeMillis();
        }
        geometryDirty=true;
        if(!sleep && panoramic && strength>0 && root.getContext().getSystemService(PowerManager.class).isInteractive() && releaseInterruptedLock()){
            phase=doze=0f;
            amount=-1;
            refresh();
        }
        root.postInvalidateOnAnimation();
    }
    // Reverse on the same curve. A suspended display must not consume
    // the whole transition in the first frame after wake.
    void advanceClock(){
        if(phase==destination)return;
        long now=android.os.SystemClock.uptimeMillis();
        int i=destination==1f?6:7;
        float step=Math.min(34L,Math.max(0L,now-frameTime))/(float)duration(i,options[i]);
        frameTime=now;
        phase=i==6?Math.min(1f,phase+step):Math.max(0f,phase-step);
        doze=phase*phase*(3f-2f*phase);
        if(phase!=destination)root.postInvalidateOnAnimation();
    }
    void configure(){
        if(root==null)return;
        aod=hasAodClock();
        boolean sleep=!root.getContext().getSystemService(PowerManager.class).isInteractive();
        if(doze<0 || strength==0 || !aod)phase=doze=destination=aod && sleep?1f:0f;
        animateClock(sleep);
        int saved=state(root.getContext());
        options=decode(saved);
        strength=(saved&8)==0?0:options[0];
        amount=-1;
        refresh();
    }
    ContentObserver observer; void initializeClockObserver(){main=new Handler(Looper.getMainLooper());observer=new ContentObserver(main){
        public void onChange(boolean self){configure();}
    };
    }
    // A cancelled OneShot can re-layout the same clock without reattaching it.
    // Re-measure after layout, before the next frame is submitted.
    boolean geometryDirty;
    final ViewTreeObserver.OnGlobalLayoutListener layoutChanged=()->geometryDirty=true;
    final ViewTreeObserver.OnPreDrawListener beforeDraw=()->{
        if(root==null || strength==0 || (!root.isShown() && !geometryDirty))return true;
        try{
            advanceClock();
            if(geometryDirty || digits.isEmpty() || !digits.get(0).isAttachedToWindow()){
                geometryDirty=false;
                refresh();
            }else{
                float next=strength/5f*(1f-doze);
                if(next!=amount)render(next);
            }
        }catch(RuntimeException e){
            log(Log.WARN,TAG,"Clock layout",e);
        }
        return true;
    };
    void releaseClockViews(){
        if(root==null)return;
        root.getContext().getContentResolver().unregisterContentObserver(observer);
        ViewTreeObserver tree=root.getViewTreeObserver();
        if(tree.isAlive()){
            tree.removeOnGlobalLayoutListener(layoutChanged);
            tree.removeOnPreDrawListener(beforeDraw);
        }

        if(transitionAnimator!=null)transitionAnimator.cancel();
        render(0);digits.clear();root=null;
        detachedAt=android.os.SystemClock.uptimeMillis();
    }
    void installShade(ClassLoader loader)throws Exception{
        initializeClockObserver(); trackGlass(); log(Log.WARN,TAG,"Installing clock hooks"); Class<?> slider=loader.loadClass("com.oplus.systemui.keyguard.view.CustomOplusKeyguardStyleClock");
        hook(slider.getDeclaredMethod("onAttachedToWindow")).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain->{
            Object result=chain.proceed();
            releaseClockViews();
            root=(View)chain.getThisObject();
            if(android.os.SystemClock.uptimeMillis()-detachedAt>500)doze=-1;
            log(Log.WARN,TAG,"Clock attached"); Context c=root.getContext();

            c.getContentResolver().registerContentObserver(Settings.System.getUriFor(KEY),false,observer);
            for(String key:AOD_KEYS)
                c.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(key),false,observer);
            configure();
            geometryDirty=true;
            root.getViewTreeObserver().addOnGlobalLayoutListener(layoutChanged);
            root.getViewTreeObserver().addOnPreDrawListener(beforeDraw);
            return result;
        });
        hook(slider.getDeclaredMethod("onDetachedFromWindow")).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain->{
            if(chain.getThisObject()==root)releaseClockViews();
            return chain.proceed();
        });
        // Some ColorOS builds deliver or replay a clock state independently
        // of the wake lifecycle. Never replay a stale state after reversal.
        try{
            Class<?> controller=loader.loadClass("com.oplus.systemui.keyguard.clockstyle.KeyguardStyleClockControllerImpl");
            hook(controller.getDeclaredMethod("deliverPluginClockState",int.class,String.class,int.class,boolean.class,boolean.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain->{
                    Object result=chain.proceed();
                    int state=(Integer)chain.getArgs().get(0);
                    if(state==2 || state==3 || state==5){
                        if(Looper.myLooper()==Looper.getMainLooper())syncPower();
                        else main.post(this::syncPower);
                    }
                    return result;
                });
        }catch(ReflectiveOperationException | LinkageError | RuntimeException ignored){}
        try{
            Class<?> shots=loader.loadClass("com.oplus.systemui.keyguard.oneshot.OneShotAnimController");
            getShot=shots.getDeclaredMethod("getOneShotState");
            finishShot=shots.getDeclaredMethod("handleSleepOrOccluded",String.class);
            getShot.setAccessible(true); finishShot.setAccessible(true); hook(shots.getDeclaredMethod("doStartLockAnim",android.view.SurfaceControl.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain->{
                oneShot=new java.lang.ref.WeakReference<>(chain.getThisObject());
                return chain.proceed();
            });
        }catch(ReflectiveOperationException | RuntimeException | LinkageError ignored){}
        Class<?> life=loader.loadClass("com.android.systemui.keyguard.WakefulnessLifecycle");
        for(boolean sleep:new boolean[]{true,false}){
            String name=sleep?"dispatchStartedGoingToSleep":"dispatchStartedWakingUp";
            hook(life.getDeclaredMethod(name,int.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain->{
                boolean early=!sleep && panoramic && Looper.myLooper()==Looper.getMainLooper();
                if(early)animateClock(false);
                Object result=chain.proceed();
                if(early)return result;
                if(Looper.myLooper()==Looper.getMainLooper())animateClock(sleep);
                else main.post(this::syncPower);
                return result;
            });
        }
    }
}
