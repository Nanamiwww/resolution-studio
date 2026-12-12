package resstudio.ui;

import resstudio.core.Progress;
import java.awt.*;
import java.awt.event.*;
import java.util.concurrent.*;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

/** Keep a single analysis transaction open until the worker has actually left the image. */
final class WorkDialog<T> extends JDialog {
    interface Job<V> { V compute(Progress progress) throws Exception; }
    private final JLabel message=new JLabel("正在准备…");
    private final JLabel elapsed=Widgets.muted("");
    private final JProgressBar bar=new JProgressBar();
    private final JButton stop=new JButton("取消");
    private volatile boolean cancelled, sealed;
    private volatile Thread thread;
    private final SwingWorker<T,Void> worker;
    private WorkDialog(Window owner,String title, Job<T> task) {
        super(owner,title,ModalityType.DOCUMENT_MODAL);
        setName("analysisProgress");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setResizable(false);
        JPanel body=new JPanel(new BorderLayout(0,15));
        body.setBorder(new EmptyBorder(22,24,17,24));
        message.putClientProperty("html.disable",true);
        message.setPreferredSize(new Dimension(352,23));
        message.setFont(Theme.font(Font.BOLD,14));body.add(message,BorderLayout.NORTH);
        bar.setIndeterminate(true);bar.setPreferredSize(new Dimension(352,8));body.add(bar);
        JPanel bottom=new JPanel(new BorderLayout());bottom.add(elapsed);bottom.add(stop,BorderLayout.EAST);
        body.add(bottom,BorderLayout.SOUTH);setContentPane(body);
        stop.addActionListener(e->cancel());
        addWindowListener(new WindowAdapter(){public void windowClosing(WindowEvent e){cancel();}});
        getRootPane().registerKeyboardAction(e->cancel(),KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE,0),JComponent.WHEN_IN_FOCUSED_WINDOW);
        worker=new SwingWorker<T,Void>(){
            protected T doInBackground() throws Exception {
                synchronized(WorkDialog.this){if(cancelled)throw new CancellationException();thread=Thread.currentThread();}
                try{return task.compute(WorkDialog.this::progress);}
                finally {synchronized(WorkDialog.this){thread=null;sealed=true;}}
            }
            protected void done(){dispose();}
        };
        pack();setLocationRelativeTo(owner);
    }
    private synchronized void progress(int value,String text) {
        if(cancelled)throw new CancellationException();
        if(value>=100)sealed=true; // atomic file commit has started
        SwingUtilities.invokeLater(()->{
            if(cancelled || !isDisplayable())return;
            message.setText(text);message.setToolTipText(text);
            bar.setIndeterminate(value<0);bar.setValue(Math.max(0,value));stop.setEnabled(!sealed);
        });
    }
    private synchronized void cancel(){
        if(sealed || cancelled)return;
        cancelled=true;stop.setEnabled(false);message.setText("正在取消…");
        if(thread!=null)thread.interrupt();
    }
    static <V> V run(Window owner,String title,Job<V> task) throws Exception {
        if(!SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Swing event thread required");
        WorkDialog<V> d=new WorkDialog<>(owner,title,task);
        long start=System.nanoTime();
        Timer t=new Timer(125,e->d.elapsed.setText(String.format(java.util.Locale.ROOT,"已用 %.1f 秒",(System.nanoTime()-start)/1e9)));
        t.start();d.worker.execute();
        try{d.setVisible(true);}
        finally {t.stop();}
        if(d.cancelled)throw new CancellationException();
        try{return d.worker.get();}
        catch(ExecutionException ex){
            if(ex.getCause() instanceof Exception)throw (Exception)ex.getCause();
            throw ex;
        }
    }
    static <V> V large(Window owner,String title,boolean heavy,Job<V> job) {
        try{return heavy?run(owner,title,job):job.compute(Progress.NONE);}
        catch(RuntimeException ex){throw ex;}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }
}
