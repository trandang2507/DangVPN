#ifndef LibXray_Bridging_Header_h
#define LibXray_Bridging_Header_h

#include <stdlib.h>

extern char* CGoInvoke(char* requestJSON);
extern void CGoFree(char* value);

#endif
