const {execFileSync}=require('node:child_process');
const path=require('node:path');
execFileSync(require('ffmpeg-static'),['-y','-f','lavfi','-i','testsrc2=size=640x360:rate=24','-f','lavfi','-i','sine=frequency=440:sample_rate=44100','-t','3','-c:v','libx264','-pix_fmt','yuv420p','-c:a','aac','-movflags','+faststart',path.join(__dirname,'../public/demo.mp4')],{stdio:'inherit'});
