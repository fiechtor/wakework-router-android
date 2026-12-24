package dev.beau.wakerouter;

import android.content.Context;
import com.k2fsa.sherpa.onnx.*;
import java.io.*;

/** Shared construction of the local sherpa-onnx keyword spotter for live listening and offline evaluation. */
final class KwsFactory {
    private KwsFactory(){}
    static File copy(Context c,String name)throws IOException{
        File dir=new File(c.getFilesDir(),"models");
        if(!dir.exists()&&!dir.mkdirs())throw new IOException("Cannot create model directory");
        File out=new File(dir,name);
        if(out.exists()&&out.length()>0)return out;
        File tmp=new File(dir,name+".tmp");
        try(InputStream in=c.getAssets().open("model/"+name);OutputStream os=new FileOutputStream(tmp)){
            byte[] buffer=new byte[65536];int n;
            while((n=in.read(buffer))!=-1)os.write(buffer,0,n);
        }
        if(!tmp.renameTo(out))throw new IOException("Cannot install model");
        return out;
    }
    static float threshold(int sensitivity){return sensitivity==1?0.15f:sensitivity==2?0.4f:0.25f;}
    static float score(int sensitivity){return sensitivity==1?2.0f:sensitivity==2?1.0f:1.5f;}
    static KeywordSpotter create(Context c,String keywords,int sensitivity)throws Exception{
        File tokens=copy(c,"tokens.txt");
        File keyFile=new File(tokens.getParentFile(),"keywords.txt");
        try(FileOutputStream out=new FileOutputStream(keyFile)){out.write(keywords.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        OnlineModelConfig model=new OnlineModelConfig();
        OnlineTransducerModelConfig transducer=new OnlineTransducerModelConfig();
        transducer.setEncoder(copy(c,"encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());
        transducer.setDecoder(copy(c,"decoder-epoch-13-avg-2-chunk-16-left-64.onnx").getAbsolutePath());
        transducer.setJoiner(copy(c,"joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx").getAbsolutePath());
        model.setTransducer(transducer);
        model.setTokens(tokens.getAbsolutePath());
        model.setNumThreads(1);
        model.setProvider("cpu");
        KeywordSpotterConfig conf=new KeywordSpotterConfig();
        conf.setModelConfig(model);
        conf.setKeywordsFile(keyFile.getAbsolutePath());
        conf.setKeywordsThreshold(threshold(sensitivity));
        conf.setKeywordsScore(score(sensitivity));
        conf.setNumTrailingBlanks(2);
        return new KeywordSpotter(null,conf);
    }
}
