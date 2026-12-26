package io.github.nikacraft516.ekwingx;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

/**
 * 听说套题（ExamAct 内置的旧版 Avalon + RequireJS H5）的专属整体秒做。
 *
 * 不复用作业客观题的 Vue 探针：听说卷七个部分全部是录音评测（单词、短语、短文、
 * 听选信息、回答问题、信息转述、询问信息）。Avalon 每个部分的 ViewModel 都有
 * recordData 与 complete()：我们在本地按录答段数写入 EngineRecordResult 形态的
 * 结果并调用它自己的 complete()，让 H5 自己刷新答题卡、保存草稿和提交服务端。
 * 不使用麦克风，也不调用真实评测。
 */
public class ExamInstant {
    static final Handler sHandler = new Handler(Looper.getMainLooper());
    static Start sStart;
    static Activity sAct;

    public static void onResume(Activity act) {
        sAct = act;
        if (sStart != null) {
            sHandler.removeCallbacks(sStart);
        }
        sStart = new Start(act);
        sHandler.postDelayed(sStart, 1200L);
    }

    public static void onPause(Activity act) {
        if (act == sAct) {
            if (sStart != null) {
                sHandler.removeCallbacks(sStart);
                sStart = null;
            }
        }
    }

    static class Start implements Runnable {
        final Activity act;

        Start(Activity act) {
            this.act = act;
        }

        @Override
        public void run() {
            try {
                sStart = null;
                if (act.isFinishing() || act.isDestroyed() || !sActIs(act)) {
                    return;
                }
                Config c = Config.load(act);
                if (!c.enabled || !c.exam) {
                    return;
                }
                android.webkit.WebView wv = MainHook.findWebView(act.getWindow().getDecorView());
                if (wv == null) {
                    MainHook.write("exam: 没找到 ExamAct WebView，跳过");
                    return;
                }
                int score = Math.max(0, Math.min(100, c.score));
                MainHook.write("exam: Avalon 整体秒做启动 localScore=" + score
                        + "（七部分本地录答 → complete() → H5 自动交卷）");
                wv.evaluateJavascript(buildDriver(score), new MainHook.JsCallback("examauto"));
            } catch (Throwable t) {
                MainHook.write("exam: start FAILED " + t + "\n"
                        + android.util.Log.getStackTraceString(t));
            }
        }
    }

    /** 当前前台仍然是这个 ExamAct（避免在退出后的旧 WebView 上继续执行）。 */
    static boolean sActIs(Activity act) {
        return sAct == act;
    }

    static String buildDriver(int localScore) {
        int score = Math.max(0, Math.min(100, localScore));
        return "(function(){try{"
                + "if(window.__ekxExamTimer){clearInterval(window.__ekxExamTimer);window.__ekxExamTimer=null}"
                + "var av=avalon.vmodels,S=window.__ekxExamState={phase:'advance',t:Date.now(),log:[],submitted:false,submitAttempts:0,lastClick:0,last:''};"
                + "function flat(){var c=av.answer_card_ctrl.model_list_info,out=[];for(var g=0;g<c.length;g++)for(var j=0;j<c[g].ques_list.length;j++)out.push(c[g].ques_list[j]);return out}"
                + "function visibleByText(text){var all=document.querySelectorAll('*');for(var i=all.length-1;i>=0;i--){var e=all[i];if(e.children.length===0&&String(e.textContent).trim()===text&&e.getClientRects().length){return e}}return null}"
                + "function goodRecords(id,m,n){"
                + "var qs=m.ques_list||[],arr=[],now=Math.floor(Date.now()/1000);"
                + "for(var j=0;j<n;j++){"
                + "arr.push({_from:'unisound',audioUrl:'https://files.cloud.ssapi.cn/ekwingx/instant_'+id+'_'+j+'.mp3',begin:0,end:1200,engine_type:2,"
                + "fluency:" + score + ",integrity:" + score + ",pronunciation:" + score + ",score:'" + score + ".00',sence:" + score + ",tone:" + score + ",stress:" + score + ",rhythm:" + score + ","
                + "recordId:'instant_'+id+'_'+j,refText:qs.length>j?[qs[j].real_text||qs[j].text||'']:[m.real_text||''],details:[],sentences:[],statics:[],"
                + "model_id:id,model_type:m.model_type,ques_id:qs.length>j?qs[j].id:-1,recordPath:'',offline:false,_is_format:true,_os:'Android',_sub_time:now})"
                + "}return arr}"
                + "function tick(){try{S.t=Date.now();"
                + "if(S.phase==='done'||S.phase==='submitted'){clearInterval(window.__ekxExamTimer);window.__ekxExamTimer=null;return}"
                + "if(S.phase==='advance'){var btn=visibleByText('下一题');if(!btn){S.phase='seek';return}S.phase='wait';S.lastClick=Date.now();btn.click();return}"
                + "if(S.phase==='wait'){S.phase='seek';return}"
                + "var list=flat(),target=null;for(var z=0;z<list.length;z++){if(!list[z].is_finish){target=list[z];break}}"
                + "if(!target){var sub=document.querySelector('.btm-submit-btn');if(sub&&S.submitAttempts===0){S.submitAttempts=1;S.submitted=true;S.phase='submitted';S.log.push('CLICK_SUBMIT');try{sub.click()}catch(e){}return}"
                + "var nx=visibleByText('下一题');if(nx&&Date.now()-S.lastClick>900){S.lastClick=Date.now();nx.click()}return}"
                + "var id=target.model_id,v=av[id];if(!v){S.last='waitvm '+id;return}"
                + "if(v.isComplete){S.last='alreadyVM '+id;S.phase='advance';return}"
                + "try{v.pause()}catch(e){}"
                + "var m=GLO_INFO.model_list[id],steps=v.stepArr||[],n=0;for(var i=0;i<steps.length;i++){if(steps[i].type==='record')n++}"
                + "if(!n){S.last='no record steps '+id;return}"
                + "v.recordData=goodRecords(id,m,n);v.isComplete=false;"
                + "try{v.complete()}catch(e){S.last='ERR '+id+' '+e;return}"
                + "S.log.push(id+' '+m.type+' n='+n+' done='+v.isComplete);S.last='done '+id;S.phase=v.isComplete?'advance':'seek';"
                + "}catch(e){S.last='OUTER '+e}}"
                + "window.__ekxExamTimer=setInterval(tick,600);"
                + "return 'AUTOPILOT_STARTED score=" + score + " pending='+flat().filter(function(q){return !q.is_finish}).map(function(q){return q.model_id}).join(',');"
                + "}catch(e){return 'ERR '+e.stack}})()";
    }
}
