package resstudio.io;

import resstudio.core.Progress;
import resstudio.core.Naming;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

/** Relocate references in a freshly read project, without modifying the open document or its files. */
public final class SharePackage {
    private final Map<String,Object> root;
    private final List<Source> files=new ArrayList<>();
    private final File original;
    private final Map<File,String> digests=new HashMap<>();
    private static final Pattern PATH=Pattern.compile("(?i)[a-z]:[/\\\\]|\\\\\\\\|file:/|(?:^|[\\s(（=:：])(?:\\.\\.[/\\\\]|/{1,2}(?![/\\s])[^/\\s]+/)");
    public static String safeText(String text) {
        if(text==null)return "";
        if(text.indexOf('/')<0 && text.indexOf('\\')<0)return text;
        String[] lines=text.split("\\r?\\n",-1);
        for(int i=0;i<lines.length;i++)if(PATH.matcher(lines[i]).find())lines[i]="[目录已隐藏]";
        return String.join("\n",lines);
    }
    private static final class Source {
        File file;
        String relative,hash;
    }
    private static Object scrub(Object x) {
        if(x instanceof String)return safeText((String)x);
        if(x instanceof List){
            List<Object> out=new ArrayList<>();
            for(Object v:(List<?>)x)out.add(scrub(v));
            return out;
        }
        if(x instanceof Map){
            Map<String,Object> out=new LinkedHashMap<>();
            for(Map.Entry<String,Object> e:Json.obj(x).entrySet()){
                if(!safeText(e.getKey()).equals(e.getKey()))continue;
                out.put(e.getKey(),scrub(e.getValue()));
            }
            return out;
        }
        return x;
    }
    public SharePackage(File project) throws IOException { this(project, null); }

    public SharePackage(File project, String expected) throws IOException {
        original=project.getCanonicalFile();
        ProjectIO.Document doc=ProjectIO.open(original);
        if(expected!=null && !expected.equals(doc.revision))
            throw new ProjectIO.Conflict("磁盘上的项目已更改。请重新打开项目，或将当前分析另存后分享。");
        Map<String,Object> data=doc.data;
        link(Json.obj(data,"image"));
        Map<String,Object> edge=Json.obj(data,"edge");
        if(edge!=null && Json.list(edge,"saved")!=null)for(Object r:Json.list(edge,"saved")) link(Json.obj(Json.obj(r),"source"));
        root=Json.obj(scrub(data));
        Map<String,Object> px=Json.obj(root,"pixel");
        if(px!=null)px.remove("inheritedFrom");
        ProjectIO.naming(root);
        CardRecord.read(root);
    }
    private void link(Map<String,Object> ref) throws IOException {
        if(ref==null || (ref.get("path")==null && ref.get("relative")==null))return;
        List<File> choices=ProjectIO.imageCandidates(ref,original);
        if(choices.isEmpty())throw new IOException("项目文件引用无效");
        String hash=Json.str(ref,"sha256");
        File chosen=null;
        for(File f:new LinkedHashSet<>(choices))if(f.isFile()){
            if(chosen==null)chosen=f;
            if(hash==null || choices.size()==1)break;
            try {
                if(!digests.containsKey(f))digests.put(f,ProjectIO.sha256(f,()->{Progress.check();return false;}));
                if(hash.equalsIgnoreCase(digests.get(f))){chosen=f;break;}
            }catch(IOException unreadable){Progress.check();}
        }
        File path=(chosen==null?choices.get(0):chosen).getCanonicalFile();
        Source source=null;
        for(Source item:files)if(item.file.equals(path) && Objects.equals(hash,item.hash)){source=item;break;}
        if(source==null){
            source=new Source();source.file=path;source.hash=hash;
            String name=path.getName();
            int dot=name.lastIndexOf('.');
            String extension=dot>0 && name.substring(dot).matches("\\.[A-Za-z0-9]{1,12}")?name.substring(dot):"";
            String base=Naming.safeStem(extension.isEmpty()?name:name.substring(0,dot));
            source.relative=String.format(Locale.ROOT,"images/%03d/",files.size()+1)+base+extension;
            files.add(source);
        }
        ref.put("path",source.relative);ref.put("relative",source.relative);
    }
    public String inventory(boolean fullPaths){
        StringBuilder b=new StringBuilder();
        for(Source s:files)b.append(s.hash==null?"[未校验] ":"")
                .append(fullPaths?s.file.getPath():s.file.getName()).append('\n');
        return b.toString();
    }
    public int count(){return files.size();}
    private static void entry(ZipOutputStream z,String name,String text)throws IOException{
        z.putNextEntry(new ZipEntry(name));z.write(text.getBytes(StandardCharsets.UTF_8));z.closeEntry();
    }
    public void write(File target,boolean include,Progress progress)throws IOException{
        File output=target.getCanonicalFile();
        if(output.equals(original))throw new IOException("输出与工程文件相同");
        for(Source s:files)if(output.equals(s.file))throw new IOException("输出与原图相同");
        ExportFiles.write(target,out->{
            try(ZipOutputStream z=new ZipOutputStream(out,StandardCharsets.UTF_8)){
                StringBuilder inventory=new StringBuilder();
                for(int i=0;i<files.size();i++){
                    Source s=files.get(i);
                    progress.step(98*i/files.size(),"核对来源 "+(i+1)+" / "+files.size());
                    if(include){
                        if(s.hash==null || !s.hash.matches("[0-9A-Fa-f]{64}"))throw new IOException("缺少校验值，无法附带 "+s.file.getName());
                        if(!s.file.isFile())throw new IOException("找不到来源图像 "+s.file.getName());
                        MessageDigest digest;
                        try{digest=MessageDigest.getInstance("SHA-256");}
                        catch(NoSuchAlgorithmException impossible){throw new IOException(impossible);}
                        z.putNextEntry(new ZipEntry(s.relative));
                        try(InputStream in=Files.newInputStream(s.file.toPath())){
                            byte[] buf=new byte[65536];int n;
                            while((n=in.read(buf))!=-1){Progress.check();digest.update(buf,0,n);z.write(buf,0,n);}
                        }
                        z.closeEntry();
                        StringBuilder hex=new StringBuilder();
                        for(byte v:digest.digest())hex.append(String.format(Locale.ROOT,"%02x",v&255));
                        if(!hex.toString().equalsIgnoreCase(s.hash))throw new IOException("校验不一致，未写入分享包 · "+s.file.getName());
                    }
                    inventory.append(s.hash!=null && s.hash.matches("[0-9a-fA-F]{64}")?s.hash:"未校验").append("  ").append(s.relative).append('\n');
                }
                entry(z,"analysis.rsproj",Json.write(root));
                entry(z,"来源清单.txt","\uFEFF"+inventory);
                entry(z,"打开说明.txt","\uFEFF请完整解压后打开 analysis.rsproj。\r\n"
                        +(include?"已附带清单中的来源文件，重开时请核对结果。":"未附带图像。请按来源清单补齐相对路径，或只恢复已保存的对比记录。")
                        +"\r\n线对历史保留测量结果和设置，不自动收集其他历史图像。\r\n");
            }
            progress.step(100,"完成分享包");
        });
    }
}
