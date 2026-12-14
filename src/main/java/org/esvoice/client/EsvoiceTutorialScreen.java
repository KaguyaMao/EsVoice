package org.esvoice.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import de.maxhenkel.voicechat.VoicechatClient;
import de.maxhenkel.voicechat.voice.client.ClientManager;
import de.maxhenkel.voicechat.voice.client.SoundManager;
import de.maxhenkel.voicechat.voice.client.microphone.MicrophoneManager;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.Supplier;

public final class EsvoiceTutorialScreen extends Screen {
    private enum Page {
        WELCOME("欢迎"), OUTPUT("播放设备"), MIC("麦克风"), KEYS("通话键位"), END("结束");
        final String label;
        Page(String label) { this.label = label; }
    }
    private static final int TEXT = 0xFFF0F2E8, SECOND = 0xFFC0C6B8, THIRD = 0xFF9CA591,
            DISABLED = 0xFF6E7864, YELLOW = 0xFFFFD45C, PANEL = 0xA6111410;
    private static final int W = 600, H = 338;
    private static final ResourceLocation TN = new ResourceLocation("esvoice", "welcome/tn.png");
    private static final String[] INTRO = {
            "STM是基于Minecraft及其模组的一个偏向拟真玩法的包含载具，步兵，后勤与战术支援等需要玩家高度配合的大规模战场模拟服务器，如果您玩过类似《Squad》，《人间炼狱》，《ARMA》系列等游戏，您将能较快上手本服务器玩法",
            "为了能使您获得较为良好的游戏体验并和其它玩家进行良好的沟通，我们需要你来完成一些测试与设置",
            "这不会消耗您太长时间"
    };
    private static final String WARNING = "如果您真的无法使用麦克风或受限于特殊原因无法说话，我们并不强求，但这也意味着您与队友的沟通效率将严重受限，我们也不推荐您担任更重要的兵种";
    private record VoiceBinding(KeyMapping key, String label, String description) {}
    private static final VoiceBinding[] KEYS = {
            new VoiceBinding(EsvoiceClientModEvents.PUBLIC_VOICE, "公共语音", "临近玩家沟通"),
            new VoiceBinding(EsvoiceClientModEvents.SQUAD_VOICE, "小队语音", "小队员之间无距离限制沟通"),
            new VoiceBinding(EsvoiceClientModEvents.COMMAND_VOICE, "指挥语音", "小队长与指挥官之间的沟通")
    };
    private final WelcomeAudio audio = new WelcomeAudio();
    private final Screen parent;
    private final boolean replay;
    private Page page = Page.WELCOME, next;
    private long visibleSince, modalSince, leavingSince;
    private boolean modal, skipped, hide = true, showDevices, changedDevice;
    private List<String> devices = List.of();
    private int firstDevice;
    private KeyMapping recording;
    private float scale, left, top, opacity = 1, slide;
    private String error = "";

    public EsvoiceTutorialScreen(Screen parent, boolean replay) {
        super(Component.literal("STM 欢迎与语音设置"));
        this.parent = parent;
        this.replay = replay;
    }

    // Older release builds query this from their post-login voice handler.
    public static boolean isFinished() { return true; }

    @Override protected void init() {
        scale = Math.min(width / (float)W, height / (float)H);
        left = (width-W*scale)/2;
        top = (height-H*scale)/2;
        controls();
    }

    private long remaining() {
        if (!modal && page == Page.KEYS) return 0;
        long start = modal ? modalSince : visibleSince;
        return start == 0 ? 6 : Math.max(0, (6000 - (Util.getMillis()-start) + 999) / 1000);
    }
    private String confirmLabel() {
        String label = page == Page.END ? "确认" : "确定";
        long seconds = remaining();
        return seconds == 0 ? label : label + "（" + seconds + " 秒）";
    }
    private void confirm() {
        if (remaining() != 0 || next != null) return;
        if (modal) {
            skipped = true;
            modal = false;
            go(Page.END);
        } else if (page == Page.END) {
            try { WelcomeClient.finish(hide); }
            catch (IOException e) { error = "设置保存失败：" + e.getMessage(); return; }
            VoicechatClient.CLIENT_CONFIG.onboardingFinished.set(true).save();
            if (ClientManager.getClient() != null) ClientManager.getPlayerStateManager().onFinishOnboarding();
            minecraft.setScreen(parent);
        } else go(Page.values()[page.ordinal()+1]);
    }
    private void go(Page target) {
        audio.stop();
        error = "";
        next = target;
        leavingSince = Util.getMillis();
    }
    private void closeModal() { modal = false; controls(); }
    private void controls() {
        clearWidgets();
        setFocused(null);
        if (modal) {
            button(302,199,52,()->"取消",this::closeModal,0x2657D38C,()->true);
            confirmButton(362,199,70);
            return;
        }
        if (showDevices) {
            int count = Math.min(6, devices.size()-firstDevice);
            for (int i=0;i<count;i++) {
                String name = devices.get(firstDevice+i);
                button(255,98+i*19,235,()->displayDevice(name),()->selectDevice(name),
                        name.equals(device()) ? 0x40F0F2E8 : 0x1AF0F2E8,()->true);
            }
            button(255,218,45,()->"返回",this::closeDevices);
            button(385,218,48,()->"上一组",()->scrollDevices(-6),0x1AF0F2E8,()->firstDevice>0);
            button(442,218,48,()->"下一组",()->scrollDevices(6),0x1AF0F2E8,()->firstDevice+6<devices.size());
            return;
        }
        if (page == Page.OUTPUT || page == Page.MIC) {
            boolean mic = page == Page.MIC;
            button(263,100,219,()->displayDevice(device())+"  ▾",this::openDevices);
            double value = mic ? VoicechatClient.CLIENT_CONFIG.microphoneGain.get() : VoicechatClient.CLIENT_CONFIG.voiceChatVolume.get();
            addRenderableWidget(new Slider(263,135,164,mic ? (value+40)/64 : value/3, v -> {
                if (mic) VoicechatClient.CLIENT_CONFIG.microphoneGain.set(Math.rint(v*64)-40).save();
                else VoicechatClient.CLIENT_CONFIG.voiceChatVolume.set(Math.round(v*300)/100D).save();
            }));
            if (mic) {
                button(263,202,63,()->audio.active(WelcomeAudio.Mode.MIC)?"停止试音":"开始试音",()->audio.toggle(WelcomeAudio.Mode.MIC));
                button(334,202,119,()->(audio.monitor?"[✓] ":"[ ] ")+"回听我的声音",()->audio.monitor=!audio.monitor);
                button(103,248,55,()->"跳过",()->{
                    audio.stop(); modal=true; modalSince=Util.getMillis(); controls();
                });
            } else {
                button(263,162,58,()->audio.active(WelcomeAudio.Mode.SAMPLE)?"停止试听":"试听",()->audio.toggle(WelcomeAudio.Mode.SAMPLE));
                button(425,204,57,()->audio.active(WelcomeAudio.Mode.STEREO)?"停止测试":"开始测试",()->audio.toggle(WelcomeAudio.Mode.STEREO));
            }
        }
        if (page == Page.KEYS) {
            for (int i=0;i<KEYS.length;i++) {
                KeyMapping key = KEYS[i].key();
                button(421,104+i*40,62,()->recording==key?"请按键…":"更改绑定",()->recording=key);
            }
        }
        if (page == Page.END) button(258,205,84,()->(hide?"[✓] ":"[ ] ")+"不再显示",()->hide=!hide);
        boolean center = page == Page.WELCOME || page == Page.END;
        confirmButton(center ? 261 : 422,248,76);
    }
    private void confirmButton(int x,int y,int w) {
        button(x,y,w,this::confirmLabel,this::confirm,0x38F0F2E8,()->remaining()==0 && next==null);
    }
    private void button(int x,int y,int w,Supplier<String> label,Runnable action) {
        button(x,y,w,label,action,0x1AF0F2E8,()->true);
    }
    private void button(int x,int y,int w,Supplier<String> label,Runnable action,int normal,BooleanSupplier enabled) {
        addRenderableWidget(new Button(x,y,w,18,Component.literal(label.get()),b->{
            if (enabled.getAsBoolean() && next==null) action.run();
        },supplier -> supplier.get()) {
            @Override public void renderWidget(GuiGraphics g,int mx,int my,float pt) {
                active=enabled.getAsBoolean() && next==null;
                setMessage(Component.literal(label.get()));
                int bg=active ? (isHoveredOrFocused()?0x4DF0F2E8:normal) : 0x0AF0F2E8;
                g.fill(getX(),getY(),getX()+getWidth(),getY()+height,fade(bg));
                String text=font.plainSubstrByWidth(getMessage().getString(),getWidth()-5);
                center(g,text,getX()+getWidth()/2,getY()+5,active?TEXT:DISABLED);
            }
        });
    }
    private final class Slider extends AbstractSliderButton {
        final DoubleConsumer change;
        Slider(int x,int y,int w,double initial,DoubleConsumer change) {
            super(x,y,w,18,Component.literal("音量"),Mth.clamp(initial,0,1));
            this.change=change;
        }
        @Override protected void applyValue(){ change.accept(value); }
        @Override protected void updateMessage(){}
        @Override public void renderWidget(GuiGraphics g,int x,int y,float pt) {
            int mid=getY()+9, pos=getX()+4+(int)((getWidth()-8)*value);
            g.fill(getX()+4,mid,getX()+getWidth()-4,mid+2,fade(0x40F0F2E8));
            g.fill(getX()+4,mid,pos,mid+2,fade(SECOND));g.fill(pos-1,mid-3,pos+2,mid+5,fade(TEXT));
        }
    }
    private String device() {
        return page==Page.MIC ? VoicechatClient.CLIENT_CONFIG.microphone.get() : VoicechatClient.CLIENT_CONFIG.speaker.get();
    }
    private String displayDevice(String s) { return s.isBlank()?"系统默认设备":s; }
    private void openDevices() {
        List<String> list=new ArrayList<>(); list.add("");
        try {
            list.addAll(page==Page.MIC ? MicrophoneManager.deviceNames() : SoundManager.getAllSpeakers());
            devices=list.stream().distinct().toList(); firstDevice=Math.max(0,devices.indexOf(device())-2);
            showDevices=true; controls();
        } catch (RuntimeException e) { error="设备列表读取失败：" + e.getMessage(); }
    }
    private void selectDevice(String s) {
        audio.stop(); audio.error=""; error="";
        if (page==Page.MIC) VoicechatClient.CLIENT_CONFIG.microphone.set(s).save();
        else VoicechatClient.CLIENT_CONFIG.speaker.set(s).save();
        changedDevice=true; closeDevices();
    }
    private void closeDevices(){ showDevices=false; controls(); }
    private void scrollDevices(int amount){
        firstDevice=Mth.clamp(firstDevice+amount,0,Math.max(0,devices.size()-6));controls();
    }

    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float pt) {
        long now=Util.getMillis();
        if (visibleSince==0 && minecraft.getOverlay()==null) visibleSince=now;
        if (next!=null && now-leavingSince>=180) {
            page=next;next=null;visibleSince=now;audio.error="";error="";controls();
        }
        float t=visibleSince==0 ? 0 : Mth.clamp((now-visibleSince)/(page==Page.WELCOME?400f:220f),0f,1f);
        opacity=next==null ? 1-(1-t)*(1-t)*(1-t) : Mth.clamp(1-(now-leavingSince)/180f,0,1);
        slide=(1-opacity)*(next==null?4:-3);
        g.fillGradient(0,0,width,height,0xFF0D0E11,0xFF44141D);
        g.pose().pushPose();g.pose().translate(left,top,0);g.pose().scale(scale,scale,1);g.pose().translate(0,slide,0);
        drawPage(g);
        if (modal) {
            g.fill(-W,-H,W*2,H*2,0xBC101310);
            panel(g,150,101,450,226);center(g,"跳过麦克风设置？",300,116,TEXT);
            wrap(g,WARNING,166,140,268,SECOND);
        } else if (showDevices) {
            g.fill(-W,-H,W*2,H*2,0xAA111410);g.fill(246,76,499,246,0xFF191C18);
            text(g,page==Page.MIC?"选择麦克风":"选择播放设备",255,84,TEXT);
        }
        super.render(g,(int)localX(mouseX),(int)localY(mouseY),pt);
        g.pose().popPose();
    }
    private void drawPage(GuiGraphics g) {
        if (page==Page.WELCOME || page==Page.END) {
            RenderSystem.enableBlend();RenderSystem.setShaderColor(1,1,1,opacity);
            g.blit(TN,286,36,28,30,0,0,152,162,152,162);RenderSystem.setShaderColor(1,1,1,1);
        }
        String headline=switch(page){case WELCOME->"欢迎来到STM服务器";case END->"您已经完成游戏基础设置";default->page.label;};
        int headerY=(page==Page.WELCOME || page==Page.END)?77:43;
        g.pose().pushPose();g.pose().translate(300,headerY,0);g.pose().scale(1.35f,1.35f,1);center(g,headline,0,0,TEXT);g.pose().popPose();
        if (page==Page.WELCOME) {
            panel(g,92,105,508,234);int y=119;
            for(String s:INTRO) y=wrap(g,s,106,y,388,SECOND)+6;
        } else if(page==Page.END){
            panel(g,168,116,432,191);center(g,"多文明友善，勤交流沟通",300,136,SECOND);center(g,"祝您游玩愉快",300,165,TEXT);
        } else {
            String sub=switch(page){case OUTPUT->"选择语音输出设备，试听音量与左右声道";case MIC->"选择输入设备，调节增益并检查语音电平";default->"选择通话键，或沿用当前绑定";};
            center(g,sub,300,65,SECOND);
            panel(g,103,92,498,233);
            if(page==Page.KEYS){
                for (int i = 0; i < KEYS.length; i++) {
                    VoiceBinding binding = KEYS[i];
                    int y = 109 + i * 40;
                    text(g, binding.label(), 116, y - 5, TEXT);
                    text(g, binding.description(), 116, y + 8, SECOND);
                    center(g, binding.key().getTranslatedKeyMessage().getString(), 372, y, TEXT);
                    if(i<2)rule(g,y+23);
                }
            } else {
                boolean mic=page==Page.MIC;
                text(g,mic?"输入设备":"播放设备",116,105,TEXT);rule(g,126);
                text(g,mic?"麦克风增益":"语音输出音量",116,140,TEXT);
                String value=mic?String.format(java.util.Locale.ROOT,"%+.0f dB",VoicechatClient.CLIENT_CONFIG.microphoneGain.get()):Math.round(VoicechatClient.CLIENT_CONFIG.voiceChatVolume.get()*100)+"%";
                text(g,value,480-font.width(value),140,TEXT);rule(g,mic?166:192);
                if(mic){
                    text(g,"麦克风试音",116,182,TEXT);
                    int active=(int)Mth.clamp((audio.level()+60)/60*32,0,32);
                    int peak=(int)Mth.clamp((audio.peak()+60)/60*31,0,31);
                    for(int i=0;i<32;i++){
                        int color=i<active?(i<26?0xFF57D38C:0xFFFFC24B):0x30FFFFFF;
                        if(i==peak && audio.active(WelcomeAudio.Mode.MIC))color=TEXT;
                        g.fill(263+i*5,182,267+i*5,190,fade(color));
                    }
                    text(g,audio.active(WelcomeAudio.Mode.MIC)?Math.round(audio.level())+" dB":"— dB",446,181,SECOND);
                } else{
                    text(g,"左右声道测试",116,200,TEXT);
                    text(g,"布雷德利 25 mm 机炮 · 每侧三响",116,216,SECOND);
                    for(int i=0;i<2;i++){
                        boolean active=audio.active(WelcomeAudio.Mode.STEREO)&&audio.channel()==i;
                        g.fill(263+i*76,204,333+i*76,222,fade(active?0x40F0F2E8:0x0AF0F2E8));
                        center(g,i==0?"L  左声道":"R  右声道",298+i*76,209,active?TEXT:SECOND);
                    }
                }
            }
        }
        String status=error.isEmpty()?audio.error:error;
        if(!status.isEmpty()) text(g,font.plainSubstrByWidth(status,390),104,236,YELLOW);
        for(Page step:Page.values()){
            int x=82+step.ordinal()*88;
            boolean done=step.ordinal()<page.ordinal() && !(skipped && (step==Page.MIC || step==Page.KEYS));
            int c=step==page?YELLOW:done?SECOND:THIRD;
            center(g,step.label,x+42,300,c);g.fill(x,316,x+83,317,fade(step==page||done?c:0x30FFFFFF));
        }
    }
    private int fade(int argb){return (argb & 0xffffff) | Math.round((argb>>>24)*opacity)<<24;}
    private void panel(GuiGraphics g,int x,int y,int r,int b){g.fill(x,y,r,b,fade(PANEL));}
    private void rule(GuiGraphics g,int y){g.fill(116,y,482,y+1,fade(0x30FFFFFF));}
    private void center(GuiGraphics g,String s,int x,int y,int color){text(g,s,x-font.width(s)/2,y,color);}
    private void text(GuiGraphics g,String s,int x,int y,int color){if(opacity>.02f)g.drawString(font,s,x,y,fade(color),false);}
    private int wrap(GuiGraphics g,String s,int x,int y,int w,int color){
        for(var line:font.split(Component.literal(s),w)){
            if(opacity>.02f)g.drawString(font,line,x,y,fade(color),false);
            y+=font.lineHeight+4;
        }
        return y;
    }
    private double localX(double x){return (x-left)/scale;}
    private double localY(double y){return (y-top)/scale-slide;}
    @Override public boolean mouseClicked(double x,double y,int b){
        if(next!=null)return true;
        if(recording!=null){assign(InputConstants.Type.MOUSE.getOrCreate(b));return true;}
        return super.mouseClicked(localX(x),localY(y),b);
    }
    @Override public boolean mouseReleased(double x,double y,int b){return super.mouseReleased(localX(x),localY(y),b);}
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy){return super.mouseDragged(localX(x),localY(y),b,dx/scale,dy/scale);}
    @Override public boolean mouseScrolled(double x,double y,double delta){
        if(showDevices){scrollDevices(delta>0?-1:1);return true;}
        return super.mouseScrolled(localX(x),localY(y),delta);
    }
    private void assign(InputConstants.Key k){
        minecraft.options.setKey(recording,k);KeyMapping.resetMapping();minecraft.options.save();recording=null;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(recording!=null){
            if(key==GLFW.GLFW_KEY_ESCAPE) recording=null; else assign(InputConstants.getKey(key,scan));
            return true;
        }
        if(next!=null)return true;
        return super.keyPressed(key,scan,mods);
    }
    @Override public void onClose(){
        if(modal)closeModal();else if(showDevices)closeDevices();else if(replay)minecraft.setScreen(parent);
    }
    @Override public void removed(){
        audio.stop();
        if(changedDevice && ClientManager.getClient()!=null)ClientManager.getClient().reloadAudio();
        super.removed();
    }
}
